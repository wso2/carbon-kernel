/*
 * Copyright (c) 2026, WSO2 LLC. (http://www.wso2.com).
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
import com.google.gson.JsonParseException;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * A password hash that records the algorithm and the parameters that produced it.
 * <p>
 * It is stored as single-line JSON, for example
 * {@code {"algorithm":"PBKDF2","hash":"<base64>","properties":{"pbkdf2.iteration.count":"10000"}}}.
 * {@code properties} is left out when the algorithm has none. This class only parses and formats that value.
 * </p>
 */
public class SelfDescribingPasswordHash {

    private static final Log LOG = LogFactory.getLog(SelfDescribingPasswordHash.class);

    // HTML escaping is off, so the '=' padding of a base64 value is written as is.
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final String algorithm;
    private final String hash;
    private final Map<String, String> properties;

    /**
     * Creates a password hash with the algorithm and the parameters that produced it.
     *
     * @param algorithm  Algorithm that produced the hash, e.g. {@code PBKDF2}.
     * @param hash       The hash value.
     * @param properties Parameters of the algorithm, stored as strings. May be null or empty.
     */
    public SelfDescribingPasswordHash(String algorithm, String hash, Map<String, ?> properties) {

        this.algorithm = algorithm;
        this.hash = hash;
        if (properties == null || properties.isEmpty()) {
            this.properties = null;
        } else {
            this.properties = new HashMap<>();
            properties.forEach((key, value) -> this.properties.put(key, String.valueOf(value)));
        }
    }

    /**
     * Parses a value read from the user store.
     *
     * @param storedValue Value read from the user store.
     * @return The password hash, or {@code null} if the value is not in this format.
     */
    public static SelfDescribingPasswordHash parse(String storedValue) {

        try {
            SelfDescribingPasswordHash passwordHash = GSON.fromJson(storedValue, SelfDescribingPasswordHash.class);
            if (passwordHash == null || passwordHash.algorithm == null || passwordHash.hash == null) {
                return null;
            }
            return passwordHash;
        } catch (JsonParseException e) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("Stored password hash does not record its algorithm and parameters.", e);
            }
            return null;
        }
    }

    /**
     * Formats this hash as single-line JSON, to store in the user store.
     *
     * @return The JSON value to store.
     */
    public String formatAsJson() {

        return GSON.toJson(this);
    }

    public String getAlgorithm() {

        return algorithm;
    }

    public String getHash() {

        return hash;
    }

    public Map<String, String> getProperties() {

        return properties == null ? Collections.emptyMap() : Collections.unmodifiableMap(properties);
    }
}
