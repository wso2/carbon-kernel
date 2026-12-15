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

package org.wso2.carbon.user.core.jdbc;

import org.apache.tomcat.dbcp.dbcp2.BasicDataSource;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import org.wso2.carbon.user.api.RealmConfiguration;
import org.wso2.carbon.user.core.BaseTestCase;
import org.wso2.carbon.user.core.ClaimTestUtil;
import org.wso2.carbon.user.core.UserCoreConstants;
import org.wso2.carbon.user.core.UserCoreTestConstants;
import org.wso2.carbon.user.core.UserRealm;
import org.wso2.carbon.user.core.UserStoreException;
import org.wso2.carbon.user.core.common.DefaultRealm;
import org.wso2.carbon.user.core.config.TestRealmConfigBuilder;
import org.wso2.carbon.user.core.hash.SelfDescribingPasswordHash;
import org.wso2.carbon.user.core.util.DatabaseUtil;
import org.wso2.carbon.utils.Secret;
import org.wso2.carbon.utils.ServerConstants;
import org.wso2.carbon.utils.UnsupportedSecretTypeException;
import org.wso2.carbon.utils.dbcreator.DatabaseCreator;
import org.wso2.carbon.utils.multitenancy.MultitenantConstants;

import java.io.File;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

/**
 * Tests that a JDBC user store upgrades an outdated password hash at sign-in.
 */
public class JDBCUserStoreManagerMigrationTest extends BaseTestCase {

    private static final String DB_FOLDER = "target/PasswordHashMigrationTest";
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

    // SHA-512 for new hashes, SHA-256 for the ones stored before the format, with the upgrade on.
    private RealmConfiguration realmConfig(String... properties) throws Exception {

        RealmConfiguration realmConfig;
        try (InputStream inStream = getClass().getClassLoader().getResource("user-mgt-test.xml").openStream()) {
            realmConfig = TestRealmConfigBuilder.buildRealmConfigWithJDBCConnectionUrl(inStream, DB_URL);
        }
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.DIGEST_FUNCTION, "SHA-512");
        realmConfig.getUserStoreProperties().put(
                UserCoreConstants.RealmConfig.LEGACY_PASSWORD_HASH_DIGEST_FUNCTION, "SHA-256");
        realmConfig.getUserStoreProperties().put(
                UserCoreConstants.RealmConfig.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");
        realmConfig.getUserStoreProperties().put(UserCoreConstants.RealmConfig.ENABLE_PASSWORD_HASH_UPGRADE, "true");
        for (int i = 0; i < properties.length; i += 2) {
            realmConfig.getUserStoreProperties().put(properties[i], properties[i + 1]);
        }
        return realmConfig;
    }

    private JDBCUserStoreManager userStoreManager(String... properties) throws Exception {

        UserRealm realm = new DefaultRealm();
        realm.init(realmConfig(properties), ClaimTestUtil.getClaimTestData(), ClaimTestUtil.getProfileTestData(),
                MultitenantConstants.SUPER_TENANT_ID);
        return (JDBCUserStoreManager) realm.getUserStoreManager();
    }

    // Adds a user with a plain SHA-256 hash, as stored before the format was turned on.
    private void addLegacyUser(String userName) throws Exception {

        userStoreManager(JDBCRealmConstants.DIGEST_FUNCTION, "SHA-256",
                UserCoreConstants.RealmConfig.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "false")
                .addUser(userName, PASSWORD, null, null, null, false);
        Assert.assertNull(SelfDescribingPasswordHash.parse(storedPassword(userName)));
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

    private static boolean isUpgraded(String storedValue) {

        SelfDescribingPasswordHash storedHash = SelfDescribingPasswordHash.parse(storedValue);
        return storedHash != null && "SHA-512".equals(storedHash.getAlgorithm());
    }

    @Test
    public void testLegacyHashIsUpgradedAtSignIn() throws Exception {

        addLegacyUser("upgradeduser");
        JDBCUserStoreManager userStoreManager = userStoreManager();

        Assert.assertTrue(userStoreManager.doAuthenticate("upgradeduser", PASSWORD));
        String upgradedValue = storedPassword("upgradeduser");
        Assert.assertTrue(isUpgraded(upgradedValue));

        // The upgraded hash verifies, and is left as it is at the next sign-in.
        Assert.assertTrue(userStoreManager.doAuthenticate("upgradeduser", PASSWORD));
        Assert.assertFalse(userStoreManager.doAuthenticate("upgradeduser", "WrongPassword123"));
        Assert.assertEquals(storedPassword("upgradeduser"), upgradedValue);
    }

    @Test
    public void testUpgradedHashVerifiesAfterPublicSignIn() throws Exception {

        addLegacyUser("publicsigninuser");
        JDBCUserStoreManager userStoreManager = userStoreManager();

        // The public sign-in passes the password as a Secret, which is verified and then hashed again.
        Assert.assertTrue(userStoreManager.authenticate("publicsigninuser", PASSWORD));
        Assert.assertTrue(isUpgraded(storedPassword("publicsigninuser")));
        Assert.assertTrue(userStoreManager.authenticate("publicsigninuser", PASSWORD));
    }

    @Test
    public void testSelfDescribingHashVerifiesWithTheFormatOff() throws Exception {

        // Stored with the format on, then signed in after it was turned off.
        userStoreManager().addUser("formatoffuser", PASSWORD, null, null, null, false);
        String storedValue = storedPassword("formatoffuser");
        Assert.assertNotNull(SelfDescribingPasswordHash.parse(storedValue));

        JDBCUserStoreManager userStoreManager =
                userStoreManager(UserCoreConstants.RealmConfig.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "false");
        Assert.assertTrue(userStoreManager.authenticate("formatoffuser", PASSWORD));
        Assert.assertFalse(userStoreManager.authenticate("formatoffuser", "WrongPassword123"));
        Assert.assertEquals(storedPassword("formatoffuser"), storedValue);
    }

    @Test
    public void testOwnSchemeOfSubclassIsVerifiedAndNotUpgraded() throws Exception {

        // A subclass that stores passwords its own way, with the format and the upgrade on.
        JDBCUserStoreManager userStoreManager = new JDBCUserStoreManager(dataSource, realmConfig(),
                MultitenantConstants.SUPER_TENANT_ID, false) {
            @Override
            protected String preparePassword(Object password, String saltValue) throws UserStoreException {

                try {
                    return "{TEST}" + new String(Secret.getSecret(password).getChars()) + saltValue;
                } catch (UnsupportedSecretTypeException e) {
                    throw new UserStoreException(e);
                }
            }
        };
        addLegacyUser("ownschemeuser");
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE UM_USER SET UM_USER_PASSWORD='{TEST}' || ? || UM_SALT_VALUE WHERE UM_USER_NAME=?")) {
            statement.setString(1, PASSWORD);
            statement.setString(2, "ownschemeuser");
            statement.executeUpdate();
        }
        String storedValue = storedPassword("ownschemeuser");

        Assert.assertTrue(userStoreManager.doAuthenticate("ownschemeuser", PASSWORD));
        Assert.assertFalse(userStoreManager.doAuthenticate("ownschemeuser", "WrongPassword123"));
        Assert.assertEquals(storedPassword("ownschemeuser"), storedValue);
    }

    @Test
    public void testWrongPasswordIsNotUpgraded() throws Exception {

        addLegacyUser("wrongpassworduser");
        String storedValue = storedPassword("wrongpassworduser");

        Assert.assertFalse(userStoreManager().doAuthenticate("wrongpassworduser", "WrongPassword123"));
        Assert.assertEquals(storedPassword("wrongpassworduser"), storedValue);
    }

    @Test
    public void testHashIsNotUpgradedWhenTheUpgradeIsOff() throws Exception {

        addLegacyUser("upgradeoffuser");
        String storedValue = storedPassword("upgradeoffuser");

        Assert.assertTrue(userStoreManager(UserCoreConstants.RealmConfig.ENABLE_PASSWORD_HASH_UPGRADE, "false")
                .doAuthenticate("upgradeoffuser", PASSWORD));
        Assert.assertEquals(storedPassword("upgradeoffuser"), storedValue);
    }

    @Test
    public void testReadOnlyStoreIsNotUpgraded() throws Exception {

        addLegacyUser("readonlyuser");
        String storedValue = storedPassword("readonlyuser");

        JDBCUserStoreManager userStoreManager = new JDBCUserStoreManager(dataSource,
                realmConfig(UserCoreConstants.RealmConfig.PROPERTY_READ_ONLY, "true"),
                MultitenantConstants.SUPER_TENANT_ID, false);
        Assert.assertTrue(userStoreManager.doAuthenticate("readonlyuser", PASSWORD));
        Assert.assertEquals(storedPassword("readonlyuser"), storedValue);
    }

    @Test
    public void testPasswordChangedAfterSignInReadIsNotOverwritten() throws Exception {

        addLegacyUser("changeduser");

        // The password changes between the sign-in read and the upgrade.
        JDBCUserStoreManager userStoreManager = new JDBCUserStoreManager(dataSource, realmConfig(),
                MultitenantConstants.SUPER_TENANT_ID, false) {
            @Override
            protected boolean validatePassword(Object password, String storedPassword, String saltValue)
                    throws UserStoreException {

                boolean valid = super.validatePassword(password, storedPassword, saltValue);
                try (Connection connection = dataSource.getConnection();
                     PreparedStatement statement = connection.prepareStatement(
                             "UPDATE UM_USER SET UM_USER_PASSWORD=? WHERE UM_USER_NAME=?")) {
                    statement.setString(1, "changedPassword");
                    statement.setString(2, "changeduser");
                    statement.executeUpdate();
                } catch (Exception e) {
                    throw new UserStoreException(e);
                }
                return valid;
            }
        };
        Assert.assertTrue(userStoreManager.doAuthenticate("changeduser", PASSWORD));
        Assert.assertEquals(storedPassword("changeduser"), "changedPassword");
    }
}
