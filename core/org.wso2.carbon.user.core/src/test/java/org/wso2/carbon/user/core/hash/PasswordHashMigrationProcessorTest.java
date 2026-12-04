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
import org.mockito.Mockito;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import org.wso2.carbon.user.core.internal.UserStoreMgtDataHolder;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.LEGACY_PASSWORD_HASH_DIGEST_FUNCTION;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_ALGORITHM_PROPERTIES;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_DIGEST_FUNCTION;

/**
 * Unit tests for PasswordHashMigrationProcessor.
 */
public class PasswordHashMigrationProcessorTest {

    private static final String PASSWORD = "CorrectPassword123!";
    private static final String WRONG_PASSWORD = "WrongPassword123!";
    private static final String SALT = "dGVzdC1zYWx0";
    private static final String ALGORITHM = "MIGTESTALG";

    private final TestHashProviderFactory factory = new TestHashProviderFactory(ALGORITHM, "migtestalg.");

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

    private static SelfDescribingPasswordHashProcessor processor(String digestFunction, String algorithmProperties)
            throws Exception {

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, digestFunction);
        config.put(LEGACY_PASSWORD_HASH_DIGEST_FUNCTION, "SHA-256");
        if (algorithmProperties != null) {
            config.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, algorithmProperties);
        }
        return new SelfDescribingPasswordHashProcessor(config);
    }

    private static String legacyHash() throws Exception {

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, "SHA-256");
        return new PasswordHashProcessor(config).hashPassword(PASSWORD, SALT);
    }

    private static String roundsProperties(int rounds) {

        return "{\"migtestalg.rounds\":\"" + rounds + "\"}";
    }

    @Test
    public void testLegacyHashNeedsUpgrade() throws Exception {

        PasswordHashMigrationProcessor migrationProcessor =
                new PasswordHashMigrationProcessor(processor("SHA-512", null));
        Assert.assertTrue(migrationProcessor.needsUpgrade(legacyHash()));
    }

    @Test
    public void testHashInAnotherAlgorithmNeedsUpgrade() throws Exception {

        String storedValue = processor("SHA-256", null).hashPassword(PASSWORD, SALT);
        PasswordHashMigrationProcessor migrationProcessor =
                new PasswordHashMigrationProcessor(processor("SHA-512", null));
        Assert.assertTrue(migrationProcessor.needsUpgrade(storedValue));
    }

    @Test
    public void testHashWithOtherPropertiesNeedsUpgrade() throws Exception {

        String storedValue = processor(ALGORITHM, roundsProperties(1)).hashPassword(PASSWORD, SALT);
        PasswordHashMigrationProcessor migrationProcessor =
                new PasswordHashMigrationProcessor(processor(ALGORITHM, roundsProperties(2)));
        Assert.assertTrue(migrationProcessor.needsUpgrade(storedValue));
    }

    @Test
    public void testCurrentHashDoesNotNeedUpgrade() throws Exception {

        SelfDescribingPasswordHashProcessor processor = processor(ALGORITHM, roundsProperties(2));
        PasswordHashMigrationProcessor migrationProcessor = new PasswordHashMigrationProcessor(processor);
        Assert.assertFalse(migrationProcessor.needsUpgrade(processor.hashPassword(PASSWORD, SALT)));
    }

    @Test
    public void testMalformedValueDoesNotNeedUpgrade() throws Exception {

        PasswordHashMigrationProcessor migrationProcessor =
                new PasswordHashMigrationProcessor(processor("SHA-512", null));
        for (String storedValue : new String[]{"{SSHA}payload", "{\"algorithm\":\"SHA-256\"}", "{", null}) {
            Assert.assertFalse(migrationProcessor.needsUpgrade(storedValue), "Stored value: " + storedValue);
        }
    }

    @Test
    public void testUpgradedHashIsCurrentAndVerifies() throws Exception {

        SelfDescribingPasswordHashProcessor processor = processor(ALGORITHM, roundsProperties(2));
        PasswordHashMigrationProcessor migrationProcessor = new PasswordHashMigrationProcessor(processor);

        for (String storedValue : new String[]{legacyHash(),
                processor(ALGORITHM, roundsProperties(1)).hashPassword(PASSWORD, SALT)}) {
            String upgradedValue = migrationProcessor.upgradePassword(PASSWORD, storedValue, SALT);
            Assert.assertNotNull(upgradedValue);
            Assert.assertFalse(migrationProcessor.needsUpgrade(upgradedValue));
            Assert.assertEquals(SelfDescribingHash.parse(upgradedValue).getProperties().get("rounds"), "2");
            Assert.assertTrue(processor.validatePassword(PASSWORD, upgradedValue, SALT));
            Assert.assertFalse(processor.validatePassword(WRONG_PASSWORD, upgradedValue, SALT));
        }
    }

    @Test
    public void testWrongPasswordIsNotUpgraded() throws Exception {

        PasswordHashMigrationProcessor migrationProcessor =
                new PasswordHashMigrationProcessor(processor("SHA-512", null));
        Assert.assertNull(migrationProcessor.upgradePassword(WRONG_PASSWORD, legacyHash(), SALT));
    }

    @Test
    public void testUnsaltedValueIsNotUpgraded() throws Exception {

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, "SHA-256");
        String unsaltedValue = new PasswordHashProcessor(config).hashPassword(PASSWORD, null);

        PasswordHashMigrationProcessor migrationProcessor =
                new PasswordHashMigrationProcessor(processor("SHA-512", null));
        Assert.assertNull(migrationProcessor.upgradePassword(PASSWORD, unsaltedValue, null));
    }

    @Test
    public void testCurrentHashIsNotHashedAgain() throws Exception {

        SelfDescribingPasswordHashProcessor processor = Mockito.spy(processor(ALGORITHM, roundsProperties(2)));
        String storedValue = processor.hashPassword(PASSWORD, SALT);
        Mockito.clearInvocations(processor);

        Assert.assertNull(new PasswordHashMigrationProcessor(processor).upgradePassword(PASSWORD, storedValue, SALT));
        Mockito.verify(processor, Mockito.never()).hashPassword(Mockito.any(), Mockito.any());
        Mockito.verify(processor, Mockito.never()).validatePassword(Mockito.any(), Mockito.any(), Mockito.any());
    }
}
