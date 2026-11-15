/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.apache.plc4x.java.utils.auditlog.impl;

import org.apache.plc4x.java.spi.config.SecretParameters;
import org.apache.plc4x.java.spi.config.annotations.Secret;
import org.apache.plc4x.java.spi.utils.json.Json;
import org.apache.plc4x.java.spi.utils.json.JsonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamWriteConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationConfig;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.BeanPropertyWriter;
import tools.jackson.databind.ser.ValueSerializerModifier;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Keeps the fork's bean/annotation contract before handing a plain tree to the JDK writer. */
final class AuditJson {
    private static final String REDACTED = "<redacted>";
    private static final JsonMapper MAPPER = mapper();

    private AuditJson() {
    }

    private static JsonMapper mapper() {
        var module = new SimpleModule("yofc-audit-secret-properties");
        module.setSerializerModifier(new SecretModifier());
        var factory = JsonFactory.builder()
            .streamWriteConstraints(StreamWriteConstraints.builder().maxNestingDepth(Json.MAX_DEPTH).build())
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(Json.MAX_DEPTH).build())
            .build();
        return JsonMapper.builder(factory)
            .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .addModule(module)
            .build();
    }

    static String write(Object data) throws JsonException {
        try {
            // Streaming enforces depth before descending. valueToTree's TokenBuffer
            // does not enforce that boundary on cyclic containers.
            return Json.toJson(plain(MAPPER.readTree(MAPPER.writeValueAsString(data)), 0));
        } catch (RuntimeException failure) {
            throw new JsonException("Unable to serialize audit payload", failure);
        }
    }

    private static Object plain(JsonNode node, int depth) throws JsonException {
        if (depth > Json.MAX_DEPTH) {
            throw new JsonException("Audit payload nesting limit");
        }
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isObject()) {
            var result = new LinkedHashMap<String, Object>();
            for (var entry : node.properties()) {
                result.put(entry.getKey(), plain(entry.getValue(), depth + 1));
            }
            return result;
        }
        if (node.isArray()) {
            var result = new ArrayList<Object>();
            for (var value : node) {
                result.add(plain(value, depth + 1));
            }
            return result;
        }
        if (node.isString()) {
            return node.stringValue();
        }
        if (node.isNumber()) {
            return node.numberValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isBinary()) {
            return node.binaryValue();
        }
        throw new JsonException("Unsupported audit tree value");
    }

    private static Set<String> secretNames(Class<?> type) {
        return SecretParameters.fieldsOf(type).stream()
            .map(Field::getName)
            .map(value -> value.toLowerCase(Locale.ROOT))
            .collect(Collectors.toSet());
    }

    private static boolean secret(BeanPropertyWriter property, Set<String> names) {
        if (property.getAnnotation(Secret.class) != null
                || names.contains(property.getName().toLowerCase(Locale.ROOT))) {
            return true;
        }
        if (property.getMember() == null) {
            return false;
        }
        String member = property.getMember().getName();
        if (names.contains(member.toLowerCase(Locale.ROOT))) {
            return true;
        }
        if (member.startsWith("get") && member.length() > 3) {
            member = member.substring(3);
        } else if (member.startsWith("is") && member.length() > 2) {
            member = member.substring(2);
        }
        return names.contains(member.toLowerCase(Locale.ROOT));
    }

    private static final class SecretModifier extends ValueSerializerModifier {
        @Override
        public List<BeanPropertyWriter> changeProperties(SerializationConfig config,
                BeanDescription.Supplier bean, List<BeanPropertyWriter> properties) {
            var names = secretNames(bean.getBeanClass());
            var result = new ArrayList<BeanPropertyWriter>(properties.size());
            for (var property : properties) {
                result.add(secret(property, names) ? new RedactedProperty(property) : property);
            }
            return result;
        }

        @Override
        public ValueSerializer<?> modifySerializer(SerializationConfig config,
                BeanDescription.Supplier bean, ValueSerializer<?> serializer) {
            // A scalar accessor bypasses ordinary property writers. For secret-bearing
            // values, mask the whole projection without invoking that accessor.
            var valueAccessor = bean.get().findJsonValueAccessor();
            if (valueAccessor != null && (!secretNames(bean.getBeanClass()).isEmpty()
                    || valueAccessor.hasAnnotation(Secret.class))) {
                return new ValueSerializer<Object>() {
                    @Override
                    public void serialize(Object value, JsonGenerator generator, SerializationContext context) {
                        generator.writeString(REDACTED);
                    }
                };
            }
            return serializer;
        }
    }

    private static final class RedactedProperty extends BeanPropertyWriter {
        RedactedProperty(BeanPropertyWriter original) {
            super(original);
        }

        @Override
        public void serializeAsProperty(Object bean, JsonGenerator generator, SerializationContext context) {
            generator.writeName(getSerializedName());
            generator.writeString(REDACTED);
        }

        @Override
        public void serializeAsElement(Object bean, JsonGenerator generator, SerializationContext context) {
            generator.writeString(REDACTED);
        }
    }
}
