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

import org.apache.commons.lang.StringUtils;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import org.wso2.carbon.user.core.exceptions.HashProviderException;
import org.wso2.carbon.user.core.exceptions.PasswordHashingClientException;
import org.wso2.carbon.user.core.internal.UserStoreMgtDataHolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertTrue;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.ENABLE_SELF_DESCRIBING_PASSWORD_HASH;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.LEGACY_PASSWORD_HASH_ALGORITHM_PROPERTIES;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.LEGACY_PASSWORD_HASH_DIGEST_FUNCTION;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_ALGORITHM_PROPERTIES;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_DIGEST_FUNCTION;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_METHOD_PLAIN_TEXT;

public class PasswordHashProcessorTest {

    private static final String SALT = "salt";
    private static final String PASSWORD = "Wso2@test";

    private final IteratedHashProviderFactory factory = new IteratedHashProviderFactory();

    @BeforeClass
    public void registerProvider() {

        // Secret reads the server configuration, which needs carbon.home.
        if (StringUtils.isBlank(System.getProperty("carbon.home"))) {
            System.setProperty("carbon.home", new File("../../distribution/kernel/carbon-home").getAbsolutePath());
        }
        UserStoreMgtDataHolder.getInstance().setHashProviderFactory(factory);
    }

    @AfterClass
    public void unregisterProvider() {

        UserStoreMgtDataHolder.getInstance().unbindHashProviderFactory(factory);
    }

    @Test
    public void testDisabledKeepsExistingFormat() throws Exception {

        PasswordHashProcessor processor = processor("SHA-256", null, false);

        String stored = processor.hashPassword(PASSWORD, SALT);

        assertNull(SelfDescribingPasswordHash.parse(stored));
        assertTrue(processor.validatePassword(PASSWORD, stored, SALT));
    }

    @Test
    public void testEnabledWrapsMessageDigestHash() throws Exception {

        String stored = processor("SHA-256", null, true).hashPassword(PASSWORD, SALT);

        SelfDescribingPasswordHash hash = SelfDescribingPasswordHash.parse(stored);
        assertNotNull(hash);
        assertEquals(hash.getAlgorithm(), "SHA-256");
        assertEquals(hash.getHash(), processor("SHA-256", null, false).hashPassword(PASSWORD, SALT));
        assertTrue(hash.getProperties().isEmpty());
    }

    @Test
    public void testEnabledRecordsProviderParameters() throws Exception {

        String stored = processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"3\"}", true)
                .hashPassword(PASSWORD, SALT);

        SelfDescribingPasswordHash hash = SelfDescribingPasswordHash.parse(stored);
        assertNotNull(hash);
        assertEquals(hash.getAlgorithm(), IteratedHashProviderFactory.ALGORITHM);
        assertEquals(hash.getProperties(), Collections.singletonMap("iterations", "3"));
    }

    @Test
    public void testEnabledRecordsProviderDefaults() throws Exception {

        String stored = processor(IteratedHashProviderFactory.ALGORITHM, null, true).hashPassword(PASSWORD, SALT);

        assertEquals(SelfDescribingPasswordHash.parse(stored).getProperties(),
                Collections.singletonMap("iterations", "1"));
    }

    @Test
    public void testValidatesWithCurrentConfig() throws Exception {

        PasswordHashProcessor processor =
                processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"3\"}", true);
        String stored = processor.hashPassword(PASSWORD, SALT);

        assertTrue(processor.validatePassword(PASSWORD, stored, SALT));
        assertFalse(processor.validatePassword("wrong", stored, SALT));
        assertTrue(processor("SHA-256", null, true).validatePassword(PASSWORD,
                processor("SHA-256", null, true).hashPassword(PASSWORD, SALT), SALT));
    }

    @Test
    public void testValidatesWithRecordedParametersAfterConfigChange() throws Exception {

        String stored = processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"3\"}", true)
                .hashPassword(PASSWORD, SALT);
        PasswordHashProcessor changed =
                processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"5\"}", true);

        assertTrue(changed.validatePassword(PASSWORD, stored, SALT));
        assertFalse(changed.validatePassword("wrong", stored, SALT));
    }

    @Test
    public void testValidatesWithRecordedAlgorithmAfterConfigChange() throws Exception {

        String stored = processor("SHA-256", null, true).hashPassword(PASSWORD, SALT);
        PasswordHashProcessor changed = processor(IteratedHashProviderFactory.ALGORITHM, null, true);

        assertTrue(changed.validatePassword(PASSWORD, stored, SALT));
        assertFalse(changed.validatePassword(PASSWORD, stored, "other-salt"));
    }

    @Test(expectedExceptions = PasswordHashingClientException.class,
            expectedExceptionsMessageRegExp = "Error occurred while preparing password.")
    public void testUnavailableRecordedAlgorithmIsReported() throws Exception {

        // Failing as a wrong password would lock out users over a configuration problem.
        processor("SHA-256", null, true).validatePassword(PASSWORD,
                new SelfDescribingPasswordHash("UNKNOWN-ALGORITHM", "aGFzaA==", null).formatAsJson(), SALT);
    }

    @Test
    public void testValueNotInFormatVerifiesWithCurrentConfig() throws Exception {

        // Stored while the format was off, then verified with the format on.
        String plainHash = processor("SHA-256", null, false).hashPassword(PASSWORD, SALT);
        PasswordHashProcessor processor = processor("SHA-256", null, true);

        assertTrue(processor.validatePassword(PASSWORD, plainHash, SALT));
        assertFalse(processor.validatePassword("wrong", plainHash, SALT));
    }

    @Test
    public void testValueNotInFormatVerifiesWithLegacyAlgorithm() throws Exception {

        // Stored as SHA-256 before the format; the configured algorithm has changed since.
        String plainHash = processor("SHA-256", null, false).hashPassword(PASSWORD, SALT);
        PasswordHashProcessor withoutLegacy =
                processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"3\"}", true);
        assertFalse(withoutLegacy.validatePassword(PASSWORD, plainHash, SALT));

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, IteratedHashProviderFactory.ALGORITHM);
        config.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, "{\"iterations\":\"3\"}");
        config.put(ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");
        config.put(LEGACY_PASSWORD_HASH_DIGEST_FUNCTION, "SHA-256");
        PasswordHashProcessor withLegacy = new PasswordHashProcessor(config);

        assertTrue(withLegacy.validatePassword(PASSWORD, plainHash, SALT));
        assertFalse(withLegacy.validatePassword("wrong", plainHash, SALT));
    }

    @Test
    public void testValueNotInFormatVerifiesWithConfiguredParametersOfLegacyAlgorithm() throws Exception {

        // Stored with non-default parameters before the format; the legacy algorithm is the configured one.
        String plainHash = processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"3\"}", false)
                .hashPassword(PASSWORD, SALT);

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, IteratedHashProviderFactory.ALGORITHM);
        config.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, "{\"iterations\":\"3\"}");
        config.put(ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");
        config.put(LEGACY_PASSWORD_HASH_DIGEST_FUNCTION, IteratedHashProviderFactory.ALGORITHM);
        PasswordHashProcessor processor = new PasswordHashProcessor(config);

        assertTrue(processor.validatePassword(PASSWORD, plainHash, SALT));
        assertFalse(processor.validatePassword("wrong", plainHash, SALT));
    }

    @Test
    public void testValueNotInFormatVerifiesWithLegacyParametersAfterAlgorithmChange() throws Exception {

        // Stored with non-default parameters before the format; the configured algorithm has changed since.
        String plainHash = processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"3\"}", false)
                .hashPassword(PASSWORD, SALT);
        PasswordHashProcessor processor = legacyProcessor("SHA-256", null, "{\"iterations\":\"3\"}");

        assertTrue(processor.validatePassword(PASSWORD, plainHash, SALT));
        assertFalse(processor.validatePassword("wrong", plainHash, SALT));
    }

    @Test
    public void testValueNotInFormatVerifiesWithLegacyParametersAfterParameterChange() throws Exception {

        // Stored with non-default parameters before the format; the configured parameters have changed since.
        String plainHash = processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"3\"}", false)
                .hashPassword(PASSWORD, SALT);
        PasswordHashProcessor processor = legacyProcessor(IteratedHashProviderFactory.ALGORITHM,
                "{\"iterations\":\"5\"}", "{\"iterations\":\"3\"}");

        assertTrue(processor.validatePassword(PASSWORD, plainHash, SALT));
        assertFalse(processor.validatePassword("wrong", plainHash, SALT));
    }

    @Test
    public void testValueNotInFormatVerifiesWithLegacyParametersWithoutLegacyDigest() throws Exception {

        // Stored with non-default parameters before the format; only the parameters have changed since.
        String plainHash = processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"3\"}", false)
                .hashPassword(PASSWORD, SALT);

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, IteratedHashProviderFactory.ALGORITHM);
        config.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, "{\"iterations\":\"5\"}");
        config.put(ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");
        config.put(LEGACY_PASSWORD_HASH_ALGORITHM_PROPERTIES, "{\"iterations\":\"3\"}");
        PasswordHashProcessor processor = new PasswordHashProcessor(config);

        assertTrue(processor.validatePassword(PASSWORD, plainHash, SALT));
        assertFalse(processor.validatePassword("wrong", plainHash, SALT));
    }

    @Test
    public void testEnabledWithoutDigestRecordsPlainText() throws Exception {

        // Without a digest function the password is stored as it is.
        PasswordHashProcessor processor = processor(null, null, true);
        String stored = processor.hashPassword(PASSWORD, SALT);

        SelfDescribingPasswordHash hash = SelfDescribingPasswordHash.parse(stored);
        assertNotNull(hash);
        assertEquals(hash.getAlgorithm(), PASSWORD_HASH_METHOD_PLAIN_TEXT);
        assertTrue(processor.validatePassword(PASSWORD, stored, SALT));
        assertFalse(processor.validatePassword("wrong", stored, SALT));
        assertTrue(processor.isHashedWithCurrentConfig(stored));
    }

    @Test
    public void testIsHashedWithCurrentConfig() throws Exception {

        PasswordHashProcessor processor =
                processor(IteratedHashProviderFactory.ALGORITHM, "{\"iterations\":\"3\"}", true);

        assertTrue(processor.isHashedWithCurrentConfig(processor.hashPassword(PASSWORD, SALT)));
        assertFalse(processor.isHashedWithCurrentConfig(
                processor("SHA-256", null, false).hashPassword(PASSWORD, SALT)));
        assertFalse(processor.isHashedWithCurrentConfig(
                processor("SHA-256", null, true).hashPassword(PASSWORD, SALT)));
        assertFalse(processor.isHashedWithCurrentConfig(processor(IteratedHashProviderFactory.ALGORITHM,
                "{\"iterations\":\"5\"}", true).hashPassword(PASSWORD, SALT)));
    }

    private static PasswordHashProcessor processor(String digest, String properties, boolean selfDescribing)
            throws Exception {

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, digest);
        if (properties != null) {
            config.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, properties);
        }
        config.put(ENABLE_SELF_DESCRIBING_PASSWORD_HASH, String.valueOf(selfDescribing));
        return new PasswordHashProcessor(config);
    }

    // The format on, with the hashes stored before it made with ITERATED-SHA-256 and the given parameters.
    private static PasswordHashProcessor legacyProcessor(String digest, String properties, String legacyProperties)
            throws Exception {

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, digest);
        if (properties != null) {
            config.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, properties);
        }
        config.put(ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");
        config.put(LEGACY_PASSWORD_HASH_DIGEST_FUNCTION, IteratedHashProviderFactory.ALGORITHM);
        config.put(LEGACY_PASSWORD_HASH_ALGORITHM_PROPERTIES, legacyProperties);
        return new PasswordHashProcessor(config);
    }

    /**
     * Factory of a test hash provider that applies SHA-256 a configurable number of times.
     */
    private static class IteratedHashProviderFactory implements HashProviderFactory {

        static final String ALGORITHM = "ITERATED-SHA-256";

        @Override
        public HashProvider getHashProvider() {

            IteratedHashProvider provider = new IteratedHashProvider();
            provider.init();
            return provider;
        }

        @Override
        public HashProvider getHashProvider(Map<String, Object> initProperties) throws HashProviderException {

            IteratedHashProvider provider = new IteratedHashProvider();
            provider.init(initProperties);
            return provider;
        }

        @Override
        public Set<String> getHashProviderConfigProperties() {

            return Collections.singleton("iterations");
        }

        @Override
        public String getAlgorithm() {

            return ALGORITHM;
        }
    }

    private static class IteratedHashProvider implements HashProvider {

        private int iterations;

        @Override
        public void init() {

            iterations = 1;
        }

        @Override
        public void init(Map<String, Object> initProperties) {

            init();
            Object value = initProperties.get("iterations");
            if (value != null) {
                iterations = Integer.parseInt(value.toString());
            }
        }

        @Override
        public byte[] calculateHash(char[] plainText, String salt) throws HashProviderException {

            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] value = (new String(plainText) + salt).getBytes(StandardCharsets.UTF_8);
                for (int i = 0; i < iterations; i++) {
                    value = digest.digest(value);
                }
                return value;
            } catch (NoSuchAlgorithmException e) {
                throw new HashProviderException("SHA-256 is not available.", e);
            }
        }

        @Override
        public Map<String, Object> getParameters() {

            return Collections.singletonMap("iterations", iterations);
        }

        @Override
        public String getAlgorithm() {

            return IteratedHashProviderFactory.ALGORITHM;
        }
    }
}
