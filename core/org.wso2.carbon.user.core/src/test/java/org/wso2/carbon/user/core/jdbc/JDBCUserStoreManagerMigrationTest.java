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

import org.apache.commons.logging.Log;
import org.apache.tomcat.dbcp.dbcp2.BasicDataSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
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
import org.wso2.carbon.user.core.hash.PasswordHashMigrationProcessor;
import org.wso2.carbon.user.core.hash.SelfDescribingHash;
import org.wso2.carbon.user.core.util.DatabaseUtil;
import org.wso2.carbon.utils.ServerConstants;
import org.wso2.carbon.utils.dbcreator.DatabaseCreator;
import org.wso2.carbon.utils.multitenancy.MultitenantConstants;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Arrays;
import java.util.List;

/**
 * Tests that a JDBC user store upgrades a verified password hash at sign-in.
 */
public class JDBCUserStoreManagerMigrationTest extends BaseTestCase {

    private static final String DB_FOLDER = "target/PasswordHashMigrationTest";
    private static final String DB_URL = "jdbc:h2:./" + DB_FOLDER + "/CARBON_TEST";
    private static final String PASSWORD = "Password123";
    private static final String CONFIGURED_ALGORITHM = "SHA-512";
    private static final String BROKEN_SQL = "UPDATE NO_SUCH_TABLE SET UM_USER_PASSWORD=? WHERE UM_USER_NAME=? "
            + "AND UM_TENANT_ID=? AND UM_USER_PASSWORD=? AND UM_SALT_VALUE=?";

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

    /*
     * The realm configuration of a store that hashes new passwords with SHA-512 and verifies old ones with
     * SHA-256. The format and the upgrade are turned on unless switched off in the given properties.
     */
    private RealmConfiguration realmConfig(String... properties) throws Exception {

        RealmConfiguration realmConfig;
        try (InputStream inStream = getClass().getClassLoader().getResource("user-mgt-test.xml").openStream()) {
            realmConfig = TestRealmConfigBuilder.buildRealmConfigWithJDBCConnectionUrl(inStream, DB_URL);
        }
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.DIGEST_FUNCTION, CONFIGURED_ALGORITHM);
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.LEGACY_DIGEST_FUNCTION, "SHA-256");
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.ENABLE_PASSWORD_HASH_UPGRADE, "true");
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

    // Adds a user with a plain SHA-256 hash, as a store did before the format was turned on.
    private void addLegacyUser(String userName) throws Exception {

        userStoreManager(JDBCRealmConstants.DIGEST_FUNCTION, "SHA-256",
                JDBCRealmConstants.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "false")
                .addUser(userName, PASSWORD, null, null, null, false);
        Assert.assertTrue(SelfDescribingHash.parse(storedPassword(userName)).isLegacy());
    }

    private String storedPassword(String userName) throws Exception {

        return storedColumns(userName).get(0);
    }

    // The password, salt, require change and changed time columns of a user.
    private List<String> storedColumns(String userName) throws Exception {

        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT UM_USER_PASSWORD, UM_SALT_VALUE, "
                     + "UM_REQUIRE_CHANGE, UM_CHANGED_TIME FROM UM_USER WHERE UM_USER_NAME=?")) {
            statement.setString(1, userName);
            try (ResultSet resultSet = statement.executeQuery()) {
                Assert.assertTrue(resultSet.next(), "User not found: " + userName);
                return Arrays.asList(resultSet.getString(1), resultSet.getString(2), resultSet.getString(3),
                        resultSet.getString(4));
            }
        }
    }

    private void updateColumn(String userName, String column, String value) throws Exception {

        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE UM_USER SET " + column + "=? WHERE UM_USER_NAME=?")) {
            statement.setString(1, value);
            statement.setString(2, userName);
            Assert.assertEquals(statement.executeUpdate(), 1);
        }
    }

    // A store in which a column of the user changes between the sign-in read and the upgrade.
    private JDBCUserStoreManager storeThatChangesAColumn(String userName, String column, String value)
            throws Exception {

        return new JDBCUserStoreManager(dataSource, realmConfig(), MultitenantConstants.SUPER_TENANT_ID, false) {
            @Override
            protected boolean validatePassword(Object password, String storedPassword, String saltValue)
                    throws UserStoreException {

                boolean valid = super.validatePassword(password, storedPassword, saltValue);
                try {
                    updateColumn(userName, column, value);
                } catch (Exception e) {
                    throw new UserStoreException(e);
                }
                return valid;
            }
        };
    }

    // Replaces a static log of JDBCUserStoreManager with a mock, and returns the log it replaced.
    private static Log replaceLog(String field, Log replacement) throws Exception {

        Field logField = JDBCUserStoreManager.class.getDeclaredField(field);
        logField.setAccessible(true);
        Log replaced = (Log) logField.get(null);
        logField.set(null, replacement);
        return replaced;
    }

    private static boolean isUpgraded(String storedValue) {

        SelfDescribingHash storedHash = SelfDescribingHash.parse(storedValue);
        return storedHash.isSelfDescribing() && CONFIGURED_ALGORITHM.equals(storedHash.getAlgorithm());
    }

    @Test
    public void testLegacyHashIsUpgradedAtSignIn() throws Exception {

        addLegacyUser("upgradeduser");
        JDBCUserStoreManager userStoreManager = userStoreManager();

        Assert.assertTrue(userStoreManager.doAuthenticate("upgradeduser", PASSWORD));
        String upgradedValue = storedPassword("upgradeduser");
        Assert.assertTrue(isUpgraded(upgradedValue));

        // The upgraded hash verifies, and stays as it is at the next sign-in.
        Assert.assertTrue(userStoreManager.doAuthenticate("upgradeduser", PASSWORD));
        Assert.assertFalse(userStoreManager.doAuthenticate("upgradeduser", "WrongPassword123"));
        Assert.assertEquals(storedPassword("upgradeduser"), upgradedValue);
    }

    @Test
    public void testOtherColumnsArePreserved() throws Exception {

        addLegacyUser("columnsuser");
        List<String> before = storedColumns("columnsuser");

        Assert.assertTrue(userStoreManager().doAuthenticate("columnsuser", PASSWORD));
        List<String> after = storedColumns("columnsuser");
        Assert.assertTrue(isUpgraded(after.get(0)));
        Assert.assertEquals(after.subList(1, 4), before.subList(1, 4));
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

        Assert.assertTrue(userStoreManager(JDBCRealmConstants.ENABLE_PASSWORD_HASH_UPGRADE, "false")
                .doAuthenticate("upgradeoffuser", PASSWORD));
        Assert.assertEquals(storedPassword("upgradeoffuser"), storedValue);
    }

    @Test
    public void testHashIsNotUpgradedWhenTheFormatIsOff() throws Exception {

        addLegacyUser("formatoffuser");
        String storedValue = storedPassword("formatoffuser");

        Assert.assertTrue(userStoreManager(JDBCRealmConstants.DIGEST_FUNCTION, "SHA-256",
                JDBCRealmConstants.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "false")
                .doAuthenticate("formatoffuser", PASSWORD));
        Assert.assertEquals(storedPassword("formatoffuser"), storedValue);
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

        addLegacyUser("changedpassworduser");

        // The password changes between the sign-in read and the upgrade.
        JDBCUserStoreManager userStoreManager = storeThatChangesAColumn("changedpassworduser", "UM_USER_PASSWORD",
                "changedPassword");
        Assert.assertTrue(userStoreManager.doAuthenticate("changedpassworduser", PASSWORD));
        Assert.assertEquals(storedPassword("changedpassworduser"), "changedPassword");
    }

    @Test
    public void testSaltChangedAfterSignInReadIsNotOverwritten() throws Exception {

        addLegacyUser("changedsaltuser");
        String storedValue = storedPassword("changedsaltuser");

        // Only the salt changes between the sign-in read and the upgrade.
        JDBCUserStoreManager userStoreManager = storeThatChangesAColumn("changedsaltuser", "UM_SALT_VALUE",
                "changedSalt");
        Assert.assertTrue(userStoreManager.doAuthenticate("changedsaltuser", PASSWORD));
        Assert.assertEquals(storedPassword("changedsaltuser"), storedValue);
    }

    @Test
    public void testFailedUpgradeDoesNotFailTheSignIn() throws Exception {

        addLegacyUser("faileduser");
        String storedValue = storedPassword("faileduser");

        JDBCUserStoreManager userStoreManager = userStoreManager(JDBCRealmConstants.UPDATE_USER_PASSWORD_HASH,
                BROKEN_SQL);
        Assert.assertTrue(userStoreManager.doAuthenticate("faileduser", PASSWORD));
        Assert.assertEquals(storedPassword("faileduser"), storedValue);
        // The connection was left usable.
        Assert.assertTrue(userStoreManager.doAuthenticate("faileduser", PASSWORD));
    }

    @Test
    public void testUpgradeStopsAfterRepeatedFailures() throws Exception {

        addLegacyUser("stoppeduser");
        String storedValue = storedPassword("stoppeduser");
        RealmConfiguration realmConfig = realmConfig(JDBCRealmConstants.UPDATE_USER_PASSWORD_HASH, BROKEN_SQL);
        JDBCUserStoreManager userStoreManager = new JDBCUserStoreManager(dataSource, realmConfig,
                MultitenantConstants.SUPER_TENANT_ID, false);
        for (int i = 0; i < 5; i++) {
            Assert.assertTrue(userStoreManager.doAuthenticate("stoppeduser", PASSWORD));
        }

        // Once stopped, the upgrade is not tried again even though the statement would now work.
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.UPDATE_USER_PASSWORD_HASH,
                JDBCRealmConstants.UPDATE_USER_PASSWORD_HASH_SQL);
        Assert.assertTrue(userStoreManager.doAuthenticate("stoppeduser", PASSWORD));
        Assert.assertEquals(storedPassword("stoppeduser"), storedValue);
    }

    @Test
    public void testCaseInsensitiveUsernameIsUpgraded() throws Exception {

        addLegacyUser("CaseUser");

        JDBCUserStoreManager userStoreManager = new JDBCUserStoreManager(dataSource,
                realmConfig("CaseInsensitiveUsername", "true"), MultitenantConstants.SUPER_TENANT_ID, false);
        Assert.assertTrue(userStoreManager.doAuthenticate("caseuser", PASSWORD));
        Assert.assertTrue(isUpgraded(storedPassword("CaseUser")));
    }

    @Test
    public void testUpgradeIsAudited() throws Exception {

        addLegacyUser("auditeduser");
        JDBCUserStoreManager userStoreManager = userStoreManager();
        Log audit = Mockito.mock(Log.class);
        Log originalAudit = replaceLog("audit", audit);
        try {
            Assert.assertTrue(userStoreManager.doAuthenticate("auditeduser", PASSWORD));
        } finally {
            replaceLog("audit", originalAudit);
        }
        Mockito.verify(audit).info("Initiator : auditeduser | Action : Migrate Password Hash | Target : auditeduser"
                + " | Data : { FromAlgorithm : SHA-256, ToAlgorithm : SHA-512 } | Result : Success ");
    }

    @Test
    public void testUpgradeThatChangesNoRowIsNotAudited() throws Exception {

        addLegacyUser("notauditeduser");
        JDBCUserStoreManager userStoreManager = storeThatChangesAColumn("notauditeduser", "UM_USER_PASSWORD",
                "changedPassword");
        Log audit = Mockito.mock(Log.class);
        Log originalAudit = replaceLog("audit", audit);
        try {
            Assert.assertTrue(userStoreManager.doAuthenticate("notauditeduser", PASSWORD));
        } finally {
            replaceLog("audit", originalAudit);
        }
        Mockito.verifyNoInteractions(audit);
    }

    @Test
    public void testAuditFailureDoesNotStopTheUpgrade() throws Exception {

        JDBCUserStoreManager userStoreManager = userStoreManager();
        Log audit = Mockito.mock(Log.class);
        Mockito.doThrow(new IllegalStateException("Audit failure.")).when(audit).info(Mockito.any());
        Log originalAudit = replaceLog("audit", audit);
        try {
            // More users than the failures that stop the upgrade, each audited with a failure.
            for (int i = 0; i < 6; i++) {
                addLegacyUser("auditfailureuser" + i);
                Assert.assertTrue(userStoreManager.doAuthenticate("auditfailureuser" + i, PASSWORD));
                Assert.assertTrue(isUpgraded(storedPassword("auditfailureuser" + i)));
            }
        } finally {
            replaceLog("audit", originalAudit);
        }
    }

    @Test
    public void testFailureWarningNamesNoUser() throws Exception {

        addLegacyUser("warneduser");
        JDBCUserStoreManager userStoreManager = new JDBCUserStoreManager(dataSource,
                realmConfig(JDBCRealmConstants.UPDATE_USER_PASSWORD_HASH, BROKEN_SQL),
                MultitenantConstants.SUPER_TENANT_ID, false);
        Log log = Mockito.mock(Log.class);
        Log originalLog = replaceLog("log", log);
        try {
            for (int i = 0; i < 5; i++) {
                Assert.assertTrue(userStoreManager.doAuthenticate("warneduser", PASSWORD));
            }
        } finally {
            replaceLog("log", originalLog);
        }
        // One warning, when the upgrade stops, which does not name the user.
        ArgumentCaptor<Object> warning = ArgumentCaptor.forClass(Object.class);
        Mockito.verify(log).warn(warning.capture());
        Assert.assertFalse(String.valueOf(warning.getValue()).contains("warneduser"));
    }

    @Test
    public void testUncheckedExceptionDoesNotFailTheSignIn() throws Exception {

        addLegacyUser("uncheckeduser");
        String storedValue = storedPassword("uncheckeduser");
        JDBCUserStoreManager userStoreManager = userStoreManager();

        // The upgrade fails with an unchecked exception, such as one thrown by a hash provider.
        PasswordHashMigrationProcessor migrationProcessor = Mockito.mock(PasswordHashMigrationProcessor.class);
        Mockito.when(migrationProcessor.upgradePassword(Mockito.any(), Mockito.any(), Mockito.any()))
                .thenThrow(new IllegalStateException("Unchecked failure."));
        Field processorField = JDBCUserStoreManager.class.getDeclaredField("passwordHashMigrationProcessor");
        processorField.setAccessible(true);
        processorField.set(userStoreManager, migrationProcessor);

        Assert.assertTrue(userStoreManager.doAuthenticate("uncheckeduser", PASSWORD));
        Assert.assertEquals(storedPassword("uncheckeduser"), storedValue);
    }
}
