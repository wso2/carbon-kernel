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

import org.apache.commons.lang.StringUtils;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import org.wso2.carbon.user.core.exceptions.PasswordHashingClientException;
import org.wso2.carbon.user.core.internal.UserStoreMgtDataHolder;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.LEGACY_PASSWORD_HASH_DIGEST_FUNCTION;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_ALGORITHM_PROPERTIES;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_DIGEST_FUNCTION;

/**
 * Unit tests for SelfDescribingPasswordHashProcessor.
 */
public class SelfDescribingPasswordHashProcessorTest {

    private static final String PASSWORD = "CorrectPassword123!";
    private static final String WRONG_PASSWORD = "WrongPassword123!";
    private static final String SALT = "dGVzdC1zYWx0";

    // Its parameters carry the "sdtestalg." prefix, as the shipped providers' parameters do.
    private static final String PREFIXED_ALGORITHM = "SDTESTALG";
    // Its parameters carry no prefix.
    private static final String UNPREFIXED_ALGORITHM = "SDPLAINALG";

    private final TestHashProviderFactory prefixedFactory =
            new TestHashProviderFactory(PREFIXED_ALGORITHM, "sdtestalg.");
    private final TestHashProviderFactory unprefixedFactory = new TestHashProviderFactory(UNPREFIXED_ALGORITHM, "");

    @BeforeClass
    public void setUp() {

        if (StringUtils.isBlank(System.getProperty("carbon.home"))) {
            System.setProperty("carbon.home", new File("../../distribution/kernel/carbon-home").getAbsolutePath());
        }
        UserStoreMgtDataHolder.getInstance().setHashProviderFactory(prefixedFactory);
        UserStoreMgtDataHolder.getInstance().setHashProviderFactory(unprefixedFactory);
    }

    @AfterClass
    public void tearDown() {

        UserStoreMgtDataHolder.getInstance().unbindHashProviderFactory(prefixedFactory);
        UserStoreMgtDataHolder.getInstance().unbindHashProviderFactory(unprefixedFactory);
    }

    private static SelfDescribingPasswordHashProcessor processor(String digestFunction, String algorithmProperties)
            throws Exception {

        return new SelfDescribingPasswordHashProcessor(config(digestFunction, algorithmProperties));
    }

    private static SelfDescribingPasswordHashProcessor processor(String digestFunction, String algorithmProperties,
                                                                 String legacyDigestFunction) throws Exception {

        Map<String, String> config = config(digestFunction, algorithmProperties);
        config.put(LEGACY_PASSWORD_HASH_DIGEST_FUNCTION, legacyDigestFunction);
        return new SelfDescribingPasswordHashProcessor(config);
    }

    private static Map<String, String> config(String digestFunction, String algorithmProperties) {

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, digestFunction);
        if (algorithmProperties != null) {
            config.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, algorithmProperties);
        }
        return config;
    }

    private static String legacyHash(String digestFunction) throws Exception {

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, digestFunction);
        return new PasswordHashProcessor(config).hashPassword(PASSWORD, SALT);
    }

    @Test
    public void testHashRecordsTheAlgorithmAndShortPropertyNames() throws Exception {

        String storedHash = processor(PREFIXED_ALGORITHM, null).hashPassword(PASSWORD, SALT);
        SelfDescribingHash parsed = SelfDescribingHash.parse(storedHash);

        Assert.assertEquals(parsed.getAlgorithm(), PREFIXED_ALGORITHM);
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("rounds", "1");
        expected.put("size", "32");
        Assert.assertEquals(parsed.getProperties(), expected, "The algorithm prefix must be left out.");
    }

    @Test
    public void testHashVerifies() throws Exception {

        SelfDescribingPasswordHashProcessor processor = processor(PREFIXED_ALGORITHM, null);
        String storedHash = processor.hashPassword(PASSWORD, SALT);

        Assert.assertTrue(processor.validatePassword(PASSWORD, storedHash, SALT));
        Assert.assertFalse(processor.validatePassword(WRONG_PASSWORD, storedHash, SALT));
    }

    @Test
    public void testHashVerifiesWithItsRecordedParametersAfterTheConfigurationChanges() throws Exception {

        String storedHash = processor(PREFIXED_ALGORITHM, "{\"sdtestalg.rounds\":\"3\"}")
                .hashPassword(PASSWORD, SALT);
        SelfDescribingPasswordHashProcessor changed =
                processor(PREFIXED_ALGORITHM, "{\"sdtestalg.rounds\":\"5\"}");

        // The short names must be expanded back, or the provider would use its default rounds and fail.
        Assert.assertTrue(changed.validatePassword(PASSWORD, storedHash, SALT));
        Assert.assertNotEquals(changed.hashPassword(PASSWORD, SALT), storedHash);
    }

    @Test
    public void testPropertyWithoutPrefixIsKept() throws Exception {

        String storedHash = processor(UNPREFIXED_ALGORITHM, "{\"rounds\":\"3\"}").hashPassword(PASSWORD, SALT);

        Assert.assertEquals(SelfDescribingHash.parse(storedHash).getProperties().get("rounds"), "3");
        Assert.assertTrue(processor(UNPREFIXED_ALGORITHM, null).validatePassword(PASSWORD, storedHash, SALT));
    }

    @Test
    public void testLegacyHashVerifiesWithTheLegacyAlgorithm() throws Exception {

        // Two rounds, so the configured algorithm cannot verify a SHA-256 value by itself.
        SelfDescribingPasswordHashProcessor processor = processor(PREFIXED_ALGORITHM, "{\"sdtestalg.rounds\":\"2\"}",
                "SHA-256");
        String storedHash = legacyHash("SHA-256");
        Assert.assertNotEquals(SelfDescribingHash.parse(processor.hashPassword(PASSWORD, SALT)).getValue(),
                storedHash);

        Assert.assertTrue(processor.validatePassword(PASSWORD, storedHash, SALT));
        Assert.assertFalse(processor.validatePassword(WRONG_PASSWORD, storedHash, SALT));
    }

    @Test
    public void testLegacyHashVerifiesWithTheConfiguredAlgorithmWhenNoLegacyIsSet() throws Exception {

        Assert.assertTrue(processor("SHA-256", null).validatePassword(PASSWORD, legacyHash("SHA-256"), SALT));
    }

    @Test
    public void testMessageDigestHashIsSelfDescribing() throws Exception {

        SelfDescribingPasswordHashProcessor processor = processor("SHA-512", null);
        String storedHash = processor.hashPassword(PASSWORD, SALT);

        Assert.assertTrue(storedHash.startsWith("{\"algorithm\":\"SHA-512\",\"hash\":"));
        Assert.assertFalse(storedHash.contains("properties"));
        Assert.assertTrue(processor.validatePassword(PASSWORD, storedHash, SALT));
        Assert.assertFalse(processor.validatePassword(WRONG_PASSWORD, storedHash, SALT));
    }

    @Test
    public void testHashOfAnotherAlgorithmVerifiesWithThatAlgorithm() throws Exception {

        String storedHash = processor("SHA-256", null).hashPassword(PASSWORD, SALT);

        Assert.assertTrue(processor(PREFIXED_ALGORITHM, null).validatePassword(PASSWORD, storedHash, SALT));
    }

    @Test
    public void testUnknownAlgorithmIsNotRetriedAsLegacy() throws Exception {

        // The payload on its own would verify as a legacy SHA-256 hash.
        String storedHash = new SelfDescribingHash("NOSUCHALG", null, legacyHash("SHA-256")).format();

        Assert.assertFalse(processor(PREFIXED_ALGORITHM, null).validatePassword(PASSWORD, storedHash, SALT));
    }

    @Test
    public void testStoredValueNamingPlainTextNeverVerifies() throws Exception {

        String storedHash = new SelfDescribingHash("PLAIN_TEXT", null, PASSWORD).format();

        Assert.assertFalse(processor(PREFIXED_ALGORITHM, null, "PLAIN_TEXT")
                .validatePassword(PASSWORD, storedHash, SALT));
    }

    @Test
    public void testMalformedValueNeverVerifies() throws Exception {

        SelfDescribingPasswordHashProcessor processor = processor(PREFIXED_ALGORITHM, null);

        Assert.assertFalse(processor.validatePassword(PASSWORD, "{\"algorithm\":\"" + PREFIXED_ALGORITHM, SALT));
        Assert.assertFalse(processor.validatePassword(PASSWORD, null, SALT));
    }

    @Test
    public void testPlainTextStoreComparesLegacyValuesLiterally() throws Exception {

        SelfDescribingPasswordHashProcessor processor = processor(PREFIXED_ALGORITHM, null, "PLAIN_TEXT");

        Assert.assertTrue(processor.validatePassword("hello", "hello", SALT));
        // Not valid JSON, but still a plain-text password.
        Assert.assertTrue(processor.validatePassword("{hello", "{hello", SALT));
        Assert.assertFalse(processor.validatePassword("wrong", "hello", SALT));
    }

    @Test
    public void testStoredHashIsNotAcceptedAsItsOwnPassword() throws Exception {

        // Anyone who can read the stored value must not sign in with it, even in a plain-text store.
        SelfDescribingPasswordHashProcessor processor = processor(PREFIXED_ALGORITHM, null, "PLAIN_TEXT");
        String storedHash = processor.hashPassword(PASSWORD, SALT);

        Assert.assertFalse(processor.validatePassword(storedHash, storedHash, SALT));
    }

    @Test(expectedExceptions = PasswordHashingClientException.class)
    public void testPlainTextAlgorithmIsRejected() throws Exception {

        processor("PLAIN_TEXT", null);
    }

    @Test(expectedExceptions = PasswordHashingClientException.class)
    public void testMissingAlgorithmIsRejected() throws Exception {

        new SelfDescribingPasswordHashProcessor(new HashMap<>());
    }

    @Test
    public void testHashThatDoesNotFitThePasswordColumnIsRejected() throws Exception {

        SelfDescribingPasswordHashProcessor processor =
                processor(PREFIXED_ALGORITHM, "{\"sdtestalg.size\":\"200\"}");
        try {
            processor.hashPassword(PASSWORD, SALT);
            Assert.fail("A hash longer than the password column must be rejected.");
        } catch (PasswordHashingClientException e) {
            Assert.assertTrue(e.getMessage().contains(String.valueOf(SelfDescribingPasswordHashProcessor
                    .MAX_STORED_HASH_LENGTH)));
        }
    }
}
