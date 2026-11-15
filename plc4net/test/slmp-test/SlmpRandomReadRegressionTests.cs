// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements. See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership. The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License. You may obtain a copy of the License at
// https://www.apache.org/licenses/LICENSE-2.0
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied. See the License for the
// specific language governing permissions and limitations
// under the License.

using System;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using org.apache.plc4net.drivers.slmp;
using org.apache.plc4net.messages;
using org.apache.plc4net.spi.drivers;
using org.apache.plc4net.spi.drivers.messages;
using org.apache.plc4net.spi.drivers.subscriptions;
using org.apache.plc4net.transports.test;
using org.apache.plc4net.types;
using Xunit;

namespace org.apache.plc4net.test.slmp
{
    public class SlmpRandomReadRegressionTests
    {
        [Fact]
        public async Task Array_blocks_and_explicit_single_ranges_keep_batch_semantics_and_result_order()
        {
            using var transport = NewTransport();
            using var connection = NewConnection(transport);
            var server = Task.Run(() =>
            {
                var random = transport.WaitForWrittenData(25, 5000);
                transport.InjectTestData(Response(0, Convert.FromHexString("1E000000803F")));
                var wide = transport.WaitForWrittenData(21, 5000);
                transport.InjectTestData(Response(0, Convert.FromHexString("0000004000004040")));
                var explicitRange = transport.WaitForWrittenData(21, 5000);
                transport.InjectTestData(Response(0, Convert.FromHexString("1400")));
                return (random, wide, explicitRange);
            });
            var response = Assert.IsType<DefaultPlcReadResponse>(await connection.ReadRequestBuilder!
                .AddTagAddress("wide", "D10[0..1]:REAL")
                .AddTagAddress("real", "D0:REAL")
                .AddTagAddress("range", "D20[0..0]:WORD")
                .AddTagAddress("word", "D30:WORD").Build().ExecuteAsync());
            var frames = await server;
            Assert.Equal(new[] { "wide", "real", "range", "word" }, response.TagNames);
            Assert.Equal(new[] { 2.0f, 3.0f }, response.GetValue("wide")!.GetList().Select(value => value.GetFloat()));
            Assert.Equal(1.0f, response.GetValue("real")!.GetFloat());
            Assert.True(response.GetValue("range")!.IsList());
            Assert.Equal(20, response.GetValue("range")!.GetList().Single().GetInt());
            Assert.Equal(30, response.GetValue("word")!.GetInt());
            Assert.Equal(0x0403, Command(frames.random));
            Assert.Equal(new byte[] { 1, 1 }, frames.random.AsSpan(15, 2).ToArray());
            Assert.Equal(0x0401, Command(frames.wide));
            Assert.Equal(Convert.FromHexString("0A0000A80400"), frames.wide.AsSpan(15, 6).ToArray());
            Assert.Equal(0x0401, Command(frames.explicitRange));
            Assert.Equal(Convert.FromHexString("140000A80100"), frames.explicitRange.AsSpan(15, 6).ToArray());
        }

        [Fact]
        public async Task A_full_double_word_group_uses_192_points_and_keeps_all_value_boundaries()
        {
            using var transport = NewTransport();
            using var connection = NewConnection(transport);
            transport.InjectTestData(Response(0, Enumerable.Range(0, 192)
                .SelectMany(value => new byte[] { (byte)value, 0, 0, 0 }).ToArray()));
            var builder = connection.ReadRequestBuilder!;
            for (var i = 0; i < 192; i++) builder.AddTagAddress("d" + i, "D" + (i * 2) + ":DINT");
            var response = Assert.IsType<DefaultPlcReadResponse>(await builder.Build().ExecuteAsync());
            var frame = transport.GetAllWrittenData();
            Assert.Equal(785, frame.Length);
            Assert.Equal(0x0403, Command(frame));
            Assert.Equal(new byte[] { 0, 192 }, frame.AsSpan(15, 2).ToArray());
            Assert.Equal(192, response.TagNames.Count());
            for (var i = 0; i < 192; i++)
            {
                Assert.Equal(PlcResponseCode.Ok, response.GetResponseCode("d" + i));
                Assert.Equal(i, response.GetValue("d" + i)!.GetInt());
            }
        }

        [Fact]
        public async Task A_random_group_error_does_not_replace_a_separate_successful_batch_result()
        {
            using var transport = NewTransport();
            using var connection = NewConnection(transport);
            var server = Task.Run(() =>
            {
                var random = transport.WaitForWrittenData(25, 5000);
                transport.InjectTestData(Response(0x1234, Array.Empty<byte>()));
                var batch = transport.WaitForWrittenData(21, 5000);
                transport.InjectTestData(Response(0, Convert.FromHexString("10")));
                return (random, batch);
            });
            var response = Assert.IsType<DefaultPlcReadResponse>(await connection.ReadRequestBuilder!
                .AddTagAddress("first", "D0:WORD").AddTagAddress("bit", "M0:BOOL")
                .AddTagAddress("second", "D1:WORD").Build().ExecuteAsync());
            var frames = await server;
            Assert.Equal(new[] { "first", "bit", "second" }, response.TagNames);
            Assert.Equal(PlcResponseCode.RemoteError, response.GetResponseCode("first"));
            Assert.Equal(PlcResponseCode.RemoteError, response.GetResponseCode("second"));
            Assert.Null(response.GetValue("first")); Assert.Null(response.GetValue("second"));
            Assert.Equal(PlcResponseCode.Ok, response.GetResponseCode("bit"));
            Assert.True(response.GetValue("bit")!.GetBool());
            Assert.Equal(0x0403, Command(frames.random)); Assert.Equal(0x0401, Command(frames.batch));
        }

        [Fact]
        public async Task Cancelling_a_sent_random_group_keeps_the_uncorrelated_connection_unusable()
        {
            using var transport = NewTransport();
            using var connection = NewConnection(transport);
            using var cancellation = new CancellationTokenSource();
            var request = Assert.IsType<DefaultPlcReadRequest>(connection.ReadRequestBuilder!
                .AddTagAddress("first", "D0:WORD").AddTagAddress("second", "D1:WORD").Build());
            var sent = Task.Run(() =>
            {
                var frame = transport.WaitForWrittenData(25, 5000);
                cancellation.Cancel(); return frame;
            });
            await Assert.ThrowsAnyAsync<OperationCanceledException>(() => connection.Read(request, cancellation.Token));
            Assert.Equal(0x0403, Command(await sent));
            var later = Assert.IsType<DefaultPlcReadResponse>(await connection.Read(request));
            Assert.All(later.TagNames, name => Assert.Equal(PlcResponseCode.InternalError, later.GetResponseCode(name)));
            Assert.Empty(transport.GetAllWrittenData());
        }

        [Fact]
        public async Task A_queued_random_group_shares_the_existing_polling_exchange_gate()
        {
            using var transport = NewTransport();
            using var connection = NewConnection(transport);
            var pollSent = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            var releasePoll = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            var sampled = new TaskCompletionSource<SubscriptionValueEventArgs>(TaskCreationOptions.RunContinuationsAsynchronously);
            var server = Task.Run(async () =>
            {
                var poll = transport.WaitForWrittenData(21, 5000);
                pollSent.TrySetResult(true); await releasePoll.Task;
                transport.InjectTestData(Response(0, Convert.FromHexString("0A00")));
                var random = transport.WaitForWrittenData(25, 5000);
                transport.InjectTestData(Response(0, Convert.FromHexString("02000400")));
                return (poll, random);
            });
            var subscribed = (IPlcSubscriptionResponse)await connection.SubscriptionRequestBuilder!
                .AddCyclicField("watch", "D0:WORD", TimeSpan.FromMilliseconds(100)).Build().ExecuteAsync();
            var handle = subscribed.GetSubscriptionHandle("watch");
            handle.PlcSubscriptionEvent += (_, args) =>
            {
                connection.UnsubscriptionRequestBuilder!.AddHandles(handle).Build().ExecuteAsync().GetAwaiter().GetResult();
                sampled.TrySetResult((SubscriptionValueEventArgs)args);
            };
            await pollSent.Task.WaitAsync(TimeSpan.FromSeconds(5));
            var pending = connection.ReadRequestBuilder!.AddTagAddress("a", "D2:WORD")
                .AddTagAddress("b", "D4:WORD").Build().ExecuteAsync();
            await Task.Delay(20);
            Assert.False(pending.IsCompleted); Assert.Empty(transport.GetAllWrittenData());
            releasePoll.TrySetResult(true);
            var response = Assert.IsType<DefaultPlcReadResponse>(await pending);
            var sample = await sampled.Task.WaitAsync(TimeSpan.FromSeconds(5));
            var frames = await server;
            Assert.Equal(PlcResponseCode.Ok, sample.ResponseCode); Assert.Equal(10, sample.Value!.GetInt());
            Assert.Equal(2, response.GetValue("a")!.GetInt()); Assert.Equal(4, response.GetValue("b")!.GetInt());
            Assert.Equal(0x0401, Command(frames.poll)); Assert.Equal(0x0403, Command(frames.random));
            Assert.True(connection.PlcConnectionMetadata.CanSubscribe);
        }

        private static TestTransportInstance NewTransport()
            => new TestTransportInstance(new TestTransportConfiguration { ReceiveBufferSize = 4096 });
        private static SlmpConnection NewConnection(TestTransportInstance transport)
            => new SlmpConnection(ConnectionString.Parse("slmp://localhost"), transport);
        private static int Command(byte[] frame) => frame[11] | frame[12] << 8;
        private static byte[] Response(ushort endCode, byte[] data)
        {
            var length = checked((ushort)(2 + data.Length));
            return new byte[] { 0xD0, 0, 0, 0xFF, 0xFF, 3, 0, (byte)length,
                (byte)(length >> 8), (byte)endCode, (byte)(endCode >> 8) }.Concat(data).ToArray();
        }
    }
}
