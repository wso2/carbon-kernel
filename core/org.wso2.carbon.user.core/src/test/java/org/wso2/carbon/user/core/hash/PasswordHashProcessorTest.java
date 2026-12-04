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
import org.wso2.carbon.user.core.exceptions.HashProviderException;
import org.wso2.carbon.user.core.internal.UserStoreMgtDataHolder;
import org.wso2.carbon.utils.Secret;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_ALGORITHM_PROPERTIES;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_DIGEST_FUNCTION;

/**
 * Unit tests for PasswordHashProcessor.
 */
public class PasswordHashProcessorTest {

    private static final String PASSWORD = "CorrectPassword123!";
    private static final String SALT = "dGVzdC1zYWx0";
    private static final String TEST_ALGORITHM = "PROCESSORTESTALG";

    private final TestHashProviderFactory factory = new TestHashProviderFactory();

    @BeforeClass
    public void setUp() {

        if (StringUtils.isBlank(System.getProperty("carbon.home"))) {
            System.setProperty("carbon.home", new File("../../distribution/kernel/carbon-home").getAbsolutePath());
        }
        UserStoreMgtDataHolder.getInstance().setHashProviderFactory(factory);
    }

    @AfterClass
    public void tearDown() {

        UserStoreMgtDataHolder.getInstance().unbindHashProviderFactory(factory);
    }

    private PasswordHashProcessor processor(String digestFunction, String algorithmProperties) throws Exception {

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, digestFunction);
        if (algorithmProperties != null) {
            config.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, algorithmProperties);
        }
        return new PasswordHashProcessor(config);
    }

    @Test
    public void testSaltedHashLeavesTheCallersCredentialUnchanged() throws Exception {

        // Secret.getSecret() returns a Secret by reference, so salting it in place would change the caller's copy.
        PasswordHashProcessor processor = processor("SHA-256", null);
        Secret credential = Secret.getSecret(PASSWORD);

        String firstHash = processor.hashPassword(credential, SALT);
        Assert.assertTrue(processor.validatePassword(credential, firstHash, SALT));

        Assert.assertEquals(new String(credential.getChars()), PASSWORD);
        Assert.assertEquals(processor.hashPassword(credential, SALT), firstHash);
    }

    @Test
    public void testAlgorithmOfAMessageDigest() throws Exception {

        PasswordHashProcessor processor = processor("SHA-256", null);

        Assert.assertEquals(processor.getAlgorithm(), "SHA-256");
        Assert.assertTrue(processor.getHashParameters().isEmpty());
    }

    @Test
    public void testAlgorithmAndParametersOfAProvider() throws Exception {

        PasswordHashProcessor processor = processor(TEST_ALGORITHM, "{\"rounds\":\"3\"}");

        Assert.assertEquals(processor.getAlgorithm(), TEST_ALGORITHM);
        // Reported as strings, although the provider holds the value as a number.
        Assert.assertEquals(processor.getHashParameters(), Collections.singletonMap("rounds", "3"));
    }

    @Test
    public void testDefaultParametersOfAProvider() throws Exception {

        Assert.assertEquals(processor(TEST_ALGORITHM, null).getHashParameters(),
                Collections.singletonMap("rounds", "1"));
    }

    @Test
    public void testNoAlgorithmConfigured() throws Exception {

        PasswordHashProcessor processor = new PasswordHashProcessor(new HashMap<>());

        Assert.assertNull(processor.getAlgorithm());
        Assert.assertTrue(processor.getHashParameters().isEmpty());
    }

    /**
     * A deterministic HashProvider whose output depends on a configurable round count.
     */
    private static class TestHashProvider implements HashProvider {

        private static final String ROUNDS = "rounds";
        private int rounds = 1;

        @Override
        public void init() {

            rounds = 1;
        }

        @Override
        public void init(Map<String, Object> initProperties) {

            Object configuredRounds = initProperties.get(ROUNDS);
            if (configuredRounds instanceof String) {
                rounds = Integer.parseInt((String) configuredRounds);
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
                return value;
            } catch (NoSuchAlgorithmException e) {
                throw new HashProviderException("Could not calculate the test hash.", e);
            }
        }

        @Override
        public Map<String, Object> getParameters() {

            return Collections.singletonMap(ROUNDS, rounds);
        }

        @Override
        public String getAlgorithm() {

            return TEST_ALGORITHM;
        }
    }

    private static class TestHashProviderFactory implements HashProviderFactory {

        @Override
        public HashProvider getHashProvider() {

            return new TestHashProvider();
        }

        @Override
        public HashProvider getHashProvider(Map<String, Object> initProperties) {

            TestHashProvider hashProvider = new TestHashProvider();
            hashProvider.init(initProperties);
            return hashProvider;
        }

        @Override
        public Set<String> getHashProviderConfigProperties() {

            return Collections.singleton(TestHashProvider.ROUNDS);
        }

        @Override
        public String getAlgorithm() {

            return TEST_ALGORITHM;
        }
    }
}
