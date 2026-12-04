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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.commons.logging.Log;
import org.apache.tomcat.dbcp.dbcp2.BasicDataSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import org.wso2.carbon.CarbonConstants;
import org.wso2.carbon.user.api.RealmConfiguration;
import org.wso2.carbon.user.core.ClaimTestUtil;
import org.wso2.carbon.user.core.UserCoreTestConstants;
import org.wso2.carbon.user.core.UserRealm;
import org.wso2.carbon.user.core.common.AbstractUserStoreManager;
import org.wso2.carbon.user.core.common.AuthenticationResult;
import org.wso2.carbon.user.core.common.DefaultRealm;
import org.wso2.carbon.user.core.common.LoginIdentifier;
import org.wso2.carbon.user.core.common.User;
import org.wso2.carbon.user.core.config.TestRealmConfigBuilder;
import org.wso2.carbon.user.core.hash.SelfDescribingHash;
import org.wso2.carbon.user.core.util.DatabaseUtil;
import org.wso2.carbon.utils.CarbonUtils;
import org.wso2.carbon.utils.multitenancy.MultitenantConstants;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.wso2.carbon.user.core.jdbc.JDBCUserStoreTestUtil.initUserStoreManager;
import static org.wso2.carbon.user.core.jdbc.JDBCUserStoreTestUtil.setUpCarbonContext;
import static org.wso2.carbon.user.core.jdbc.JDBCUserStoreTestUtil.tearDownCarbonContext;

/**
 * Tests that each sign-in method of a unique ID JDBC user store upgrades a verified password hash.
 */
public class UniqueIDJDBCUserStoreManagerMigrationTest {

    private static final String USER_MGT_XML = "user-mgt-test-uniqueId.xml";
    private static final String DB_FOLDER = "target/UniqueIDPasswordHashMigrationTest";
    private static final String DB_URL = "jdbc:h2:./" + DB_FOLDER + "/CARBON_TEST";
    private static final String DB_SCRIPTS_HOME = "src/test/resources/dbscripts/group_uuid_disable";
    private static final String PASSWORD = "Password123";
    private static final String CONFIGURED_ALGORITHM = "SHA-512";

    private AbstractUserStoreManager userStoreManager;
    private BasicDataSource dataSource;

    @BeforeClass
    public void setUp() throws Exception {

        setUpCarbonContext();
        // Users are added with plain SHA-256 hashes, as before the format was turned on.
        AbstractUserStoreManager legacyUserStoreManager = initUserStoreManager(USER_MGT_XML, DB_FOLDER,
                DB_SCRIPTS_HOME);
        for (String userName : new String[]{"byusername", "byuserid", "byclaim", "byloginidentifier", "v2audited"}) {
            Map<String, String> claims = new HashMap<>();
            claims.put(ClaimTestUtil.CLAIM_URI1, userName + "GivenName");
            legacyUserStoreManager.addUserWithID(userName, PASSWORD, null, claims, null);
        }

        RealmConfiguration realmConfig;
        try (InputStream inStream = getClass().getClassLoader().getResourceAsStream(USER_MGT_XML)) {
            realmConfig = TestRealmConfigBuilder.buildRealmConfigWithJDBCConnectionUrl(inStream, DB_URL);
        }
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.DIGEST_FUNCTION, CONFIGURED_ALGORITHM);
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.LEGACY_DIGEST_FUNCTION, "SHA-256");
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.ENABLE_SELF_DESCRIBING_PASSWORD_HASH, "true");
        realmConfig.getUserStoreProperties().put(JDBCRealmConstants.ENABLE_PASSWORD_HASH_UPGRADE, "true");
        UserRealm realm = new DefaultRealm();
        realm.init(realmConfig, ClaimTestUtil.getClaimTestData(), ClaimTestUtil.getProfileTestData(),
                MultitenantConstants.SUPER_TENANT_ID);
        userStoreManager = (AbstractUserStoreManager) realm.getUserStoreManager();

        dataSource = new BasicDataSource();
        dataSource.setDriverClassName(UserCoreTestConstants.DB_DRIVER);
        dataSource.setUrl(DB_URL);
    }

    @AfterClass
    public void tearDown() throws Exception {

        dataSource.close();
        DatabaseUtil.closeDatabasePoolConnection();
        tearDownCarbonContext();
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

    private void assertUpgraded(String userName) throws Exception {

        SelfDescribingHash storedHash = SelfDescribingHash.parse(storedPassword(userName));
        Assert.assertTrue(storedHash.isSelfDescribing(), "Not upgraded: " + userName);
        Assert.assertEquals(storedHash.getAlgorithm(), CONFIGURED_ALGORITHM);
    }

    private static void assertSuccess(AuthenticationResult authenticationResult) {

        Assert.assertEquals(authenticationResult.getAuthenticationStatus(),
                AuthenticationResult.AuthenticationStatus.SUCCESS);
    }

    @Test
    public void testSignInWithUserNameUpgradesTheHash() throws Exception {

        Assert.assertTrue(SelfDescribingHash.parse(storedPassword("byusername")).isLegacy());
        Assert.assertTrue(userStoreManager.authenticate("byusername", PASSWORD));
        assertUpgraded("byusername");
    }

    @Test
    public void testSignInWithUserIDUpgradesTheHash() throws Exception {

        User user = userStoreManager.getUser(null, "byuserid");
        assertSuccess(userStoreManager.authenticateWithID(user.getUserID(), PASSWORD));
        assertUpgraded("byuserid");
    }

    @Test
    public void testSignInWithClaimUpgradesTheHash() throws Exception {

        assertSuccess(userStoreManager.authenticateWithID(ClaimTestUtil.CLAIM_URI1, "byclaimGivenName", PASSWORD,
                null));
        assertUpgraded("byclaim");
    }

    @Test
    public void testSignInWithLoginIdentifierUpgradesTheHash() throws Exception {

        LoginIdentifier loginIdentifier = new LoginIdentifier(ClaimTestUtil.CLAIM_URI1,
                "byloginidentifierGivenName", null, LoginIdentifier.LoginIdentifierType.CLAIM_URI);
        assertSuccess(userStoreManager.authenticateWithID(Collections.singletonList(loginIdentifier), null,
                PASSWORD));
        assertUpgraded("byloginidentifier");
    }

    @Test
    public void testUpgradeIsAuditedByUserIDInV2AuditLogs() throws Exception {

        String userID = userStoreManager.getUser(null, "v2audited").getUserID();
        Field auditField = CarbonUtils.class.getDeclaredField("audit");
        auditField.setAccessible(true);
        Log originalAudit = (Log) auditField.get(null);
        Log audit = Mockito.mock(Log.class);
        auditField.set(null, audit);
        System.setProperty(CarbonConstants.ENABLE_V2_AUDIT_LOGS, "true");
        try {
            Assert.assertTrue(userStoreManager.authenticate("v2audited", PASSWORD));
        } finally {
            System.clearProperty(CarbonConstants.ENABLE_V2_AUDIT_LOGS);
            auditField.set(null, originalAudit);
        }
        assertUpgraded("v2audited");

        ArgumentCaptor<Object> message = ArgumentCaptor.forClass(Object.class);
        Mockito.verify(audit).info(message.capture());
        JsonObject auditLog = JsonParser.parseString(String.valueOf(message.getValue())).getAsJsonObject();
        Assert.assertEquals(auditLog.get("initiatorId").getAsString(), userID);
        Assert.assertEquals(auditLog.get("targetId").getAsString(), userID);
        Assert.assertEquals(auditLog.get("action").getAsString(), "Migrate-Password-Hash");
        JsonObject data = auditLog.getAsJsonObject("data");
        Assert.assertEquals(data.get("FromAlgorithm").getAsString(), "SHA-256");
        Assert.assertEquals(data.get("ToAlgorithm").getAsString(), CONFIGURED_ALGORITHM);
    }
}
