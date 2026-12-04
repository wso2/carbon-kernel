/*
 * Copyright (c) 2026, WSO2 LLC. (https://www.wso2.com).
 *
 * WSO2 LLC. licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.wso2.carbon.user.core.hash;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.apache.commons.lang.StringUtils;

import java.io.IOException;
import java.io.StringReader;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A stored password hash that records the algorithm and the parameters that produced it, as
 * {@code {"algorithm":"<algorithm>","hash":"<value>","properties":{...}}}.
 * <p>
 * A stored value that is not a JSON object was written before this format existed and is read as
 * legacy. A value that opens an object without being a valid one is read as malformed.
 * </p>
 */
public final class SelfDescribingHash {

    private static final String ALGORITHM = "algorithm";
    private static final String HASH = "hash";
    private static final String PROPERTIES = "properties";

    private static final char OBJECT_START = '{';

    // Escaping is off, so the '=' padding of a base64 value is stored unchanged.
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private enum Format { SELF_DESCRIBING, LEGACY, MALFORMED }

    private final Format format;
    private final String algorithm;
    private final Map<String, String> properties;
    private final String value;

    /**
     * Creates a self-describing hash.
     *
     * @param algorithm  The algorithm that produced the hash.
     * @param properties The parameters that produced the hash, kept as strings.
     * @param value      The hash produced by the algorithm.
     */
    public SelfDescribingHash(String algorithm, Map<String, ?> properties, String value) {

        this(Format.SELF_DESCRIBING, algorithm, toStrings(properties), value);
    }

    private SelfDescribingHash(Format format, String algorithm, Map<String, String> properties, String value) {

        this.format = format;
        this.algorithm = algorithm;
        this.properties = properties;
        this.value = value;
    }

    /**
     * Reads a stored password hash.
     *
     * @param storedValue The value stored in the user store.
     * @return The stored hash, which is self-describing, legacy or malformed.
     */
    public static SelfDescribingHash parse(String storedValue) {

        if (storedValue == null) {
            return malformed();
        }
        // Only a JSON object is self-describing, so a value that does not open one is not parsed.
        if (storedValue.isEmpty() || storedValue.charAt(0) != OBJECT_START) {
            return new SelfDescribingHash(Format.LEGACY, null, Collections.emptyMap(), storedValue);
        }
        JsonObject storedObject = parseJsonObject(storedValue);
        if (storedObject == null) {
            return malformed();
        }

        String algorithm = readMember(storedObject, ALGORITHM);
        String hash = readMember(storedObject, HASH);
        if (StringUtils.isBlank(algorithm) || hash == null) {
            return malformed();
        }
        return new SelfDescribingHash(Format.SELF_DESCRIBING, algorithm, readProperties(storedObject), hash);
    }

    /**
     * Writes this hash in the self-describing format. The properties member is left out when empty.
     *
     * @return The value to store.
     */
    public String format() {

        if (format != Format.SELF_DESCRIBING) {
            throw new IllegalStateException("Only a self-describing hash can be formatted.");
        }
        JsonObject storedObject = new JsonObject();
        storedObject.addProperty(ALGORITHM, algorithm);
        storedObject.addProperty(HASH, value);
        if (!properties.isEmpty()) {
            JsonObject storedProperties = new JsonObject();
            properties.forEach(storedProperties::addProperty);
            storedObject.add(PROPERTIES, storedProperties);
        }
        return GSON.toJson(storedObject);
    }

    public boolean isSelfDescribing() {

        return format == Format.SELF_DESCRIBING;
    }

    public boolean isLegacy() {

        return format == Format.LEGACY;
    }

    public boolean isMalformed() {

        return format == Format.MALFORMED;
    }

    public String getAlgorithm() {

        return algorithm;
    }

    public Map<String, String> getProperties() {

        return properties;
    }

    /**
     * Returns the hash: the hash member of a self-describing value, or the whole legacy value.
     *
     * @return The hash, or null when the stored value is malformed.
     */
    public String getValue() {

        return value;
    }

    private static SelfDescribingHash malformed() {

        return new SelfDescribingHash(Format.MALFORMED, null, Collections.emptyMap(), null);
    }

    private static Map<String, String> toStrings(Map<String, ?> properties) {

        Map<String, String> stringProperties = new LinkedHashMap<>();
        if (properties != null) {
            properties.forEach((key, propertyValue) -> {
                if (propertyValue != null) {
                    stringProperties.put(key, String.valueOf(propertyValue));
                }
            });
        }
        return Collections.unmodifiableMap(stringProperties);
    }

    private static JsonObject parseJsonObject(String storedValue) {

        // A JsonReader is strict by default, so a value with unquoted member names is not accepted as JSON.
        JsonReader reader = new JsonReader(new StringReader(storedValue));
        try {
            JsonElement parsed = GSON.getAdapter(JsonElement.class).read(reader);
            boolean nothingAfter = reader.peek() == JsonToken.END_DOCUMENT;
            return nothingAfter && parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Map<String, String> readProperties(JsonObject storedObject) {

        JsonElement storedProperties = storedObject.get(PROPERTIES);
        if (storedProperties == null || !storedProperties.isJsonObject()) {
            return Collections.emptyMap();
        }
        Map<String, String> properties = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> property : storedProperties.getAsJsonObject().entrySet()) {
            if (property.getValue().isJsonPrimitive()) {
                properties.put(property.getKey(), property.getValue().getAsString());
            }
        }
        return Collections.unmodifiableMap(properties);
    }

    private static String readMember(JsonObject storedObject, String member) {

        JsonElement element = storedObject.get(member);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            return null;
        }
        return element.getAsString();
    }
}
