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
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.wso2.carbon.user.core.jdbc;

import org.apache.commons.lang.StringUtils;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import org.wso2.carbon.base.MultitenantConstants;
import org.wso2.carbon.context.PrivilegedCarbonContext;
import org.wso2.carbon.user.api.RealmConfiguration;
import org.wso2.carbon.user.core.UserCoreConstants;
import org.wso2.carbon.user.core.UserStoreException;
import org.wso2.carbon.user.core.UserStoreManager;
import org.wso2.carbon.user.core.common.AbstractUserStoreManager;
import org.wso2.carbon.user.core.model.ExpressionAttribute;
import org.wso2.carbon.user.core.model.ExpressionCondition;
import org.wso2.carbon.user.core.model.ExpressionOperation;
import org.wso2.carbon.user.core.util.JDBCRealmUtil;

import java.io.File;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;

/**
 * Tests listing the usernames of a user store domain with a condition.
 */
public class ConditionalUsernameListingTest {

    private static final String DB_URL = "jdbc:h2:mem:conditionalUsernameListingTest;DB_CLOSE_DELAY=-1";
    private static final String DOMAIN = "SECONDARY";
    private static final int TENANT_ID = -1234;
    // More users than MaxUserNameListLength, which is 100 here.
    private static final int USER_COUNT = 120;

    private Connection keepAlive;
    private UniqueIDJDBCUserStoreManager secondaryUserStoreManager;
    private AbstractUserStoreManager userStoreManager;

    @BeforeClass
    public void setUp() throws Exception {

        // The user store manager needs carbon.home and a tenant.
        if (StringUtils.isBlank(System.getProperty("carbon.home"))) {
            System.setProperty("carbon.home", new File("../../distribution/kernel/carbon-home").getAbsolutePath());
        }
        PrivilegedCarbonContext.getThreadLocalCarbonContext()
                .setTenantDomain(MultitenantConstants.SUPER_TENANT_DOMAIN_NAME);
        PrivilegedCarbonContext.getThreadLocalCarbonContext().setTenantId(MultitenantConstants.SUPER_TENANT_ID);

        Class.forName("org.h2.Driver");
        keepAlive = DriverManager.getConnection(DB_URL);
        try (Statement statement = keepAlive.createStatement()) {
            statement.execute("CREATE TABLE UM_USER (UM_ID INTEGER AUTO_INCREMENT, UM_USER_ID VARCHAR(255) NOT NULL, "
                    + "UM_USER_NAME VARCHAR(255) NOT NULL, UM_USER_PASSWORD VARCHAR(255) NOT NULL, "
                    + "UM_SALT_VALUE VARCHAR(31), UM_REQUIRE_CHANGE BOOLEAN DEFAULT FALSE, "
                    + "UM_CHANGED_TIME TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, UM_TENANT_ID INTEGER DEFAULT 0, "
                    + "PRIMARY KEY (UM_ID, UM_TENANT_ID), UNIQUE(UM_USER_ID), UNIQUE(UM_USER_NAME, UM_TENANT_ID))");
        }
        for (int i = 1; i <= USER_COUNT; i++) {
            insertUser(String.format("user%03d", i), TENANT_ID);
        }
        insertUser("otherTenantUser", 1);

        secondaryUserStoreManager = spy(buildJDBCUserStoreManager());
        Map<String, UserStoreManager> userStoreManagerHolder = new HashMap<>();
        userStoreManagerHolder.put(DOMAIN, secondaryUserStoreManager);
        userStoreManager = mock(AbstractUserStoreManager.class, CALLS_REAL_METHODS);
        setField("userStoreManagerHolder", userStoreManager, userStoreManagerHolder);
        RealmConfiguration primaryRealmConfiguration = new RealmConfiguration();
        primaryRealmConfiguration.setUserStoreProperties(new HashMap<>(Collections.singletonMap(
                UserCoreConstants.RealmConfig.PROPERTY_DOMAIN_NAME, UserCoreConstants.PRIMARY_DEFAULT_DOMAIN_NAME)));
        setField("realmConfig", userStoreManager, primaryRealmConfiguration);
    }

    @AfterClass
    public void tearDown() throws Exception {

        // The database outlives its connections (DB_CLOSE_DELAY=-1), so drop it for the next run in this JVM.
        try (Statement statement = keepAlive.createStatement()) {
            statement.execute("DROP ALL OBJECTS");
        }
        keepAlive.close();
    }

    @Test
    public void testListsEveryUserOfTheDomainWithoutResolvingEachUser() throws Exception {

        ExpressionCondition condition = new ExpressionCondition(ExpressionOperation.SW.toString(),
                ExpressionAttribute.USERNAME.toString(), "");

        List<String> usernames = userStoreManager.getUsernameList(condition, DOMAIN, null, Integer.MAX_VALUE, 0);

        List<String> expected = new ArrayList<>();
        for (int i = 1; i <= USER_COUNT; i++) {
            expected.add(String.format(DOMAIN + "/user%03d", i));
        }
        assertEquals(usernames.size(), USER_COUNT);
        assertTrue(usernames.containsAll(expected));
        // Building a user per row resolves its domain from the database, a query per user.
        verify(secondaryUserStoreManager, never()).getUser(any(), any());
        assertEquals(((TestStore) secondaryUserStoreManager).cachedUsers, 0);
    }

    @Test
    public void testSecondaryUserStoreManagerListsItsOwnUsernames() throws Exception {

        ExpressionCondition condition = new ExpressionCondition(ExpressionOperation.EQ.toString(),
                ExpressionAttribute.USERNAME.toString(), "user120");

        assertEquals(secondaryUserStoreManager.getUsernameList(condition, DOMAIN, null, 10, 0),
                Collections.singletonList(DOMAIN + "/user120"));
    }

    private UniqueIDJDBCUserStoreManager buildJDBCUserStoreManager() throws Exception {

        Map<String, String> properties = JDBCRealmUtil.getSQL(new HashMap<>());
        properties.put(UserCoreConstants.RealmConfig.PROPERTY_DOMAIN_NAME, DOMAIN);
        properties.put(UserCoreConstants.RealmConfig.PROPERTY_MAX_USER_LIST, "100");
        RealmConfiguration realmConfiguration = new RealmConfiguration();
        realmConfiguration.setUserStoreProperties(properties);

        UniqueIDJDBCUserStoreManager storeManager = new TestStore();
        setField("realmConfig", storeManager, realmConfiguration);
        setField("tenantId", storeManager, TENANT_ID);
        return storeManager;
    }

    /** The shipped store on the test database, counting the users it adds to the user ID caches. */
    private static class TestStore extends UniqueIDJDBCUserStoreManager {

        private int cachedUsers;

        @Override
        protected void addToUserIDCacheOnRead(String userID, String userName, String userStoreDomain) {

            cachedUsers++;
        }

        @Override
        protected void addToUserNameCacheOnRead(String userID, String userName, String userStoreDomain) {

            cachedUsers++;
        }

        @Override
        protected Connection getDBConnection() throws UserStoreException, SQLException {

            return DriverManager.getConnection(DB_URL);
        }
    }

    private void insertUser(String username, int tenantId) throws Exception {

        try (PreparedStatement statement = keepAlive.prepareStatement("INSERT INTO UM_USER (UM_USER_ID, "
                + "UM_USER_NAME, UM_USER_PASSWORD, UM_TENANT_ID) VALUES (?, ?, 'x', ?)")) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, username);
            statement.setInt(3, tenantId);
            statement.executeUpdate();
        }
    }

    private static void setField(String name, Object target, Object value) throws Exception {

        Field field = AbstractUserStoreManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
