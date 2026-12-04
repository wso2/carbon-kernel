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

package org.wso2.carbon.user.core.jdbc;

import org.apache.tomcat.dbcp.dbcp2.BasicDataSource;
import org.mockito.Mockito;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import org.wso2.carbon.user.api.RealmConfiguration;
import org.wso2.carbon.user.core.BaseTestCase;
import org.wso2.carbon.user.core.ClaimTestUtil;
import org.wso2.carbon.user.core.UserCoreTestConstants;
import org.wso2.carbon.user.core.UserRealm;
import org.wso2.carbon.user.core.UserStoreManager;
import org.wso2.carbon.user.core.common.DefaultRealm;
import org.wso2.carbon.user.core.config.TestRealmConfigBuilder;
import org.wso2.carbon.user.core.exceptions.HashProviderException;
import org.wso2.carbon.user.core.hash.HashProvider;
import org.wso2.carbon.user.core.hash.HashProviderFactory;
import org.wso2.carbon.user.core.hash.SelfDescribingHash;
import org.wso2.carbon.user.core.internal.UserStoreMgtDataHolder;
import org.wso2.carbon.user.core.util.DatabaseUtil;
import org.wso2.carbon.utils.ServerConstants;
import org.wso2.carbon.utils.dbcreator.DatabaseCreator;
import org.wso2.carbon.utils.multitenancy.MultitenantConstants;

import java.io.File;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Collections;

/**
 * Tests that a JDBC user store writes and verifies self-describing password hashes.
 */
public class JDBCUserStoreManagerSelfDescribingHashTest extends BaseTestCase {

    private static final String DB_FOLDER = "target/SelfDescribingHashTest";
    private static final String DB_URL = "jdbc:h2:./" + DB_FOLDER + "/CARBON_TEST";
    private static final String PASSWORD = "Password123";

    private BasicDataSource dataSource;

    @BeforeClass
    public void setUpClass() throws Exception {

        setUpForGroupIdDisabledScenarios();
        DatabaseUtil.closeDatabasePoolConnection();
        deleteDir(new File(DB_FOLDER));

        dataSource = new BasicDataSource();
        dataSource.setDriverClassName(UserCoreTestConstants.DB_DRIVER);
        dataSource.setUrl(DB_URL);
        String carbonHome = System.getProperty(ServerConstants.CARBON_HOME);
        System.setProperty(ServerConstants.CARBON_HOME, new File("src/test/resources").getAbsolutePath());
        new DatabaseCreator(dataSource).createRegistryDatabase();
        System.setProperty(ServerConstants.CARBON_HOME, carbonHome);
    }

    @AfterClass
    public void tearDownClass() throws Exception {

        dataSource.close();
        DatabaseUtil.closeDatabasePoolConnection();
    }

    private UserStoreManager userStoreManager(boolean selfDescribing) throws Exception {

        RealmConfiguration realmConfig;
        try (InputStream inStream = getClass().getClassLoader().getResource("user-mgt-test.xml").openStream()) {
            realmConfig = TestRealmConfigBuilder.buildRealmConfigWithJDBCConnectionUrl(inStream, DB_URL);
        }
        if (selfDescribing) {
            realmConfig.getUserStoreProperties().put(JDBCRealmConstants.DIGEST_FUNCTION, "SHA-512");
            realmConfig.getUserStoreProperties().put(JDBCRealmConstants.LEGACY_DIGEST_FUNCTION, "SHA-256");
            realmConfig.getUserStoreProperties().put(JDBCRealmConstants.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");
        }
        UserRealm realm = new DefaultRealm();
        realm.init(realmConfig, ClaimTestUtil.getClaimTestData(), ClaimTestUtil.getProfileTestData(),
                MultitenantConstants.SUPER_TENANT_ID);
        return realm.getUserStoreManager();
    }

    private String storedPassword(String userName) throws Exception {

        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT UM_USER_PASSWORD FROM UM_USER WHERE UM_USER_NAME=?")) {
            statement.setString(1, userName);
            try (ResultSet resultSet = statement.executeQuery()) {
                Assert.assertTrue(resultSet.next(), "User not found: " + userName);
                return resultSet.getString(1);
            }
        }
    }

    @Test
    public void testAddedUserIsStoredSelfDescribing() throws Exception {

        UserStoreManager userStoreManager = userStoreManager(true);
        userStoreManager.addUser("newuser", PASSWORD, null, null, null, false);

        SelfDescribingHash storedHash = SelfDescribingHash.parse(storedPassword("newuser"));
        Assert.assertTrue(storedHash.isSelfDescribing());
        Assert.assertEquals(storedHash.getAlgorithm(), "SHA-512");
        Assert.assertTrue(userStoreManager.authenticate("newuser", PASSWORD));
        Assert.assertFalse(userStoreManager.authenticate("newuser", "WrongPassword123"));
    }

    @Test
    public void testUpdatedCredentialIsStoredSelfDescribing() throws Exception {

        UserStoreManager userStoreManager = userStoreManager(true);
        userStoreManager.addUser("updateduser", PASSWORD, null, null, null, false);
        userStoreManager.updateCredentialByAdmin("updateduser", "NewPassword123");

        Assert.assertTrue(SelfDescribingHash.parse(storedPassword("updateduser")).isSelfDescribing());
        Assert.assertTrue(userStoreManager.authenticate("updateduser", "NewPassword123"));
        Assert.assertFalse(userStoreManager.authenticate("updateduser", PASSWORD));
    }

    @Test
    public void testUserAddedBeforeTheFormatStillAuthenticates() throws Exception {

        userStoreManager(false).addUser("olduser", PASSWORD, null, null, null, false);
        Assert.assertTrue(SelfDescribingHash.parse(storedPassword("olduser")).isLegacy());

        // Turned on with the old algorithm as the legacy one, so the plain SHA-256 value still verifies.
        UserStoreManager userStoreManager = userStoreManager(true);
        Assert.assertTrue(userStoreManager.authenticate("olduser", PASSWORD));
        Assert.assertFalse(userStoreManager.authenticate("olduser", "WrongPassword123"));
    }

    @Test
    public void testSelfDescribingUserAuthenticatesAfterTheFormatIsTurnedOff() throws Exception {

        userStoreManager(true).addUser("formatoffuser", PASSWORD, null, null, null, false);
        Assert.assertTrue(SelfDescribingHash.parse(storedPassword("formatoffuser")).isSelfDescribing());

        UserStoreManager userStoreManager = userStoreManager(false);
        Assert.assertTrue(userStoreManager.authenticate("formatoffuser", PASSWORD));
        Assert.assertFalse(userStoreManager.authenticate("formatoffuser", "WrongPassword123"));
    }

    @Test
    public void testPlainTextStoreComparesJsonLiterally() throws Exception {

        // A store with no algorithm keeps passwords in plain text too.
        for (String digestFunction : new String[]{"PLAIN_TEXT", null}) {
            RealmConfiguration realmConfig;
            try (InputStream inStream = getClass().getClassLoader().getResource("user-mgt-test.xml")
                    .openStream()) {
                realmConfig = TestRealmConfigBuilder.buildRealmConfigWithJDBCConnectionUrl(inStream, DB_URL);
            }
            if (digestFunction == null) {
                realmConfig.getUserStoreProperties().remove(JDBCRealmConstants.DIGEST_FUNCTION);
            } else {
                realmConfig.getUserStoreProperties().put(JDBCRealmConstants.DIGEST_FUNCTION, digestFunction);
            }
            JDBCUserStoreManager userStoreManager = new JDBCUserStoreManager(realmConfig,
                    MultitenantConstants.SUPER_TENANT_ID);

            // A plain-text password that looks like a self-describing hash is still compared as it is.
            String storedPassword = "{\"algorithm\":\"SHA-256\",\"hash\":\"abc\"}";
            Assert.assertTrue(userStoreManager.validatePassword(storedPassword, storedPassword, null));
            Assert.assertFalse(userStoreManager.validatePassword("abc", storedPassword, null));
        }
    }

    @Test
    public void testOverriddenPreparePasswordStillVerifies() throws Exception {

        RealmConfiguration realmConfig;
        try (InputStream inStream = getClass().getClassLoader().getResource("user-mgt-test.xml").openStream()) {
            realmConfig = TestRealmConfigBuilder.buildRealmConfigWithJDBCConnectionUrl(inStream, DB_URL);
        }
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");

        // A subclass with its own scheme, which the self-describing processor cannot verify.
        JDBCUserStoreManager userStoreManager = new JDBCUserStoreManager(realmConfig,
                MultitenantConstants.SUPER_TENANT_ID) {
            @Override
            protected String preparePassword(Object password, String saltValue) {

                return "{SSHA}" + password + saltValue;
            }
        };

        String storedPassword = "{SSHA}" + PASSWORD + "salt";
        Assert.assertTrue(userStoreManager.validatePassword(PASSWORD, storedPassword, "salt"));
        Assert.assertFalse(userStoreManager.validatePassword("WrongPassword123", storedPassword, "salt"));
    }

    @Test
    public void testOverriddenPreparePasswordVerifiesWhenLegacyProviderFails() throws Exception {

        // A legacy provider that cannot read the subclass's values and throws instead of returning false.
        HashProvider hashProvider = Mockito.mock(HashProvider.class);
        Mockito.when(hashProvider.supportsValidateHash()).thenReturn(true);
        Mockito.when(hashProvider.validateHash(Mockito.any(), Mockito.any(), Mockito.any()))
                .thenThrow(new HashProviderException("Unreadable hash."));
        HashProviderFactory factory = Mockito.mock(HashProviderFactory.class);
        Mockito.when(factory.getAlgorithm()).thenReturn("SDTHROWALG");
        Mockito.when(factory.getHashProviderConfigProperties()).thenReturn(Collections.emptySet());
        Mockito.when(factory.getHashProvider()).thenReturn(hashProvider);
        UserStoreMgtDataHolder.getInstance().setHashProviderFactory(factory);

        try {
            RealmConfiguration realmConfig;
            try (InputStream inStream = getClass().getClassLoader().getResource("user-mgt-test.xml")
                    .openStream()) {
                realmConfig = TestRealmConfigBuilder.buildRealmConfigWithJDBCConnectionUrl(inStream, DB_URL);
            }
            realmConfig.getUserStoreProperties().put(JDBCRealmConstants.LEGACY_DIGEST_FUNCTION, "SDTHROWALG");
            realmConfig.getUserStoreProperties().put(JDBCRealmConstants.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");

            JDBCUserStoreManager userStoreManager = new JDBCUserStoreManager(realmConfig,
                    MultitenantConstants.SUPER_TENANT_ID) {
                @Override
                protected String preparePassword(Object password, String saltValue) {

                    return "CUSTOM$" + password + saltValue;
                }
            };

            String storedPassword = "CUSTOM$" + PASSWORD + "salt";
            Assert.assertTrue(userStoreManager.validatePassword(PASSWORD, storedPassword, "salt"));
            Assert.assertFalse(userStoreManager.validatePassword("WrongPassword123", storedPassword, "salt"));
        } finally {
            UserStoreMgtDataHolder.getInstance().unbindHashProviderFactory(factory);
        }
    }
}
