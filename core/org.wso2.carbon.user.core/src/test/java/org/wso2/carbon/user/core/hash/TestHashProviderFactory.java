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

import org.wso2.carbon.user.core.exceptions.HashProviderException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * A test HashProviderFactory whose providers hash deterministically with a round count and an output size.
 */
class TestHashProviderFactory implements HashProviderFactory {

    private final String algorithm;
    private final String prefix;

    TestHashProviderFactory(String algorithm, String prefix) {

        this.algorithm = algorithm;
        this.prefix = prefix;
    }

    @Override
    public HashProvider getHashProvider() {

        return new TestHashProvider(algorithm, prefix);
    }

    @Override
    public HashProvider getHashProvider(Map<String, Object> initProperties) {

        TestHashProvider hashProvider = new TestHashProvider(algorithm, prefix);
        hashProvider.init(initProperties);
        return hashProvider;
    }

    @Override
    public Set<String> getHashProviderConfigProperties() {

        return new HashSet<>(Arrays.asList(prefix + "rounds", prefix + "size"));
    }

    @Override
    public String getAlgorithm() {

        return algorithm;
    }

    /**
     * A deterministic HashProvider whose output depends on a round count and an output size.
     */
    private static class TestHashProvider implements HashProvider {

        private final String algorithm;
        private final String prefix;
        private int rounds = 1;
        private int size = 32;

        TestHashProvider(String algorithm, String prefix) {

            this.algorithm = algorithm;
            this.prefix = prefix;
        }

        @Override
        public void init() {

        }

        @Override
        public void init(Map<String, Object> initProperties) {

            // Like the shipped providers, only string values are read.
            if (initProperties.get(prefix + "rounds") instanceof String) {
                rounds = Integer.parseInt((String) initProperties.get(prefix + "rounds"));
            }
            if (initProperties.get(prefix + "size") instanceof String) {
                size = Integer.parseInt((String) initProperties.get(prefix + "size"));
            }
        }

        @Override
        public byte[] calculateHash(char[] plainText, String salt) throws HashProviderException {

            try {
                MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
                byte[] value = (new String(plainText) + (salt == null ? "" : salt)).getBytes(StandardCharsets.UTF_8);
                for (int round = 0; round < rounds; round++) {
                    value = messageDigest.digest(value);
                }
                return Arrays.copyOf(value, size);
            } catch (NoSuchAlgorithmException e) {
                throw new HashProviderException("Could not calculate the test hash.", e);
            }
        }

        @Override
        public Map<String, Object> getParameters() {

            Map<String, Object> parameters = new LinkedHashMap<>();
            parameters.put(prefix + "rounds", rounds);
            parameters.put(prefix + "size", size);
            return parameters;
        }

        @Override
        public String getAlgorithm() {

            return algorithm;
        }
    }
}
