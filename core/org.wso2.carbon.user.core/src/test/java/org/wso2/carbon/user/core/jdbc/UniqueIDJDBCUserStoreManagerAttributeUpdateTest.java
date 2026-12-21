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

import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import org.wso2.carbon.user.core.ClaimTestUtil;
import org.wso2.carbon.user.core.UserCoreConstants;
import org.wso2.carbon.user.core.UserStoreException;
import org.wso2.carbon.user.core.common.AbstractUserStoreManager;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertTrue;
import static org.wso2.carbon.user.core.jdbc.JDBCUserStoreTestUtil.PASSWORD;
import static org.wso2.carbon.user.core.jdbc.JDBCUserStoreTestUtil.initUserStoreManager;
import static org.wso2.carbon.user.core.jdbc.JDBCUserStoreTestUtil.setUpCarbonContext;
import static org.wso2.carbon.user.core.jdbc.JDBCUserStoreTestUtil.tearDownCarbonContext;

/**
 * Unit tests for updating the attributes of a user in a {@link UniqueIDJDBCUserStoreManager} on SQL Server.
 */
public class UniqueIDJDBCUserStoreManagerAttributeUpdateTest {

    private static final String USER_MGT_XML = "user-mgt-test-uniqueId.xml";
    private static final String DB_FOLDER = "target/UniqueIDJDBCUserStoreManagerAttributeUpdateTest";
    private static final String DB_SCRIPTS_HOME = "src/test/resources/dbscripts/group_uuid_disable";
    private static final String GIVEN_NAME_ATTRIBUTE = "attr1";
    private static final String GIVEN_NAME = "givenName";
    private static final String GIVEN_NAME2 = "givenName2";
    private static final String UPDATED_GIVEN_NAME = "updatedGivenName";
    private static final String UPDATED_GIVEN_NAME2 = "updatedGivenName2";

    private AbstractUserStoreManager userStoreManager;
    private String userID;
    private String otherUserID;
    private String duplicateRowUserID;
    private String customisedSQLUserID;

    /**
     * Create the user store and three users with the same claims, and give the given name of the third user a second
     * row. The database is then reported as SQL Server.
     *
     * @throws Exception If the database cannot be created.
     */
    @BeforeClass
    public void setUp() throws Exception {

        setUpCarbonContext();
        userStoreManager = initUserStoreManager(USER_MGT_XML, DB_FOLDER, DB_SCRIPTS_HOME,
                MSSQLReportingDriver.class.getName());
        userID = userStoreManager.addUserWithID("attributeUpdateUser", PASSWORD, null, givenNameClaims(), null)
                .getUserID();
        otherUserID = userStoreManager.addUserWithID("attributeUpdateOtherUser", PASSWORD, null, givenNameClaims(),
                null).getUserID();
        duplicateRowUserID = userStoreManager.addUserWithID("attributeUpdateDuplicateUser", PASSWORD, null,
                givenNameClaims(), null).getUserID();
        customisedSQLUserID = userStoreManager.addUserWithID("attributeUpdateCustomSQLUser", PASSWORD, null,
                givenNameClaims(), null).getUserID();
        try (Connection dbConnection = ((UniqueIDJDBCUserStoreManager) userStoreManager).getDBConnection();
             PreparedStatement prepStmt = dbConnection.prepareStatement(
                     JDBCRealmConstants.ADD_USER_PROPERTY_WITH_ID_SQL)) {
            prepStmt.setString(1, duplicateRowUserID);
            prepStmt.setInt(2, userStoreManager.getTenantId());
            prepStmt.setString(3, GIVEN_NAME_ATTRIBUTE);
            prepStmt.setString(4, GIVEN_NAME);
            prepStmt.setString(5, UserCoreConstants.DEFAULT_PROFILE);
            prepStmt.setInt(6, userStoreManager.getTenantId());
            prepStmt.executeUpdate();
            dbConnection.commit();
        }
        MSSQLReportingDriver.setReportAsMSSQL(true);
    }

    /**
     * Release the user store and restore the global state.
     */
    @AfterClass
    public void tearDown() {

        MSSQLReportingDriver.setReportAsMSSQL(false);
        tearDownCarbonContext();
    }

    @BeforeMethod
    public void clearPreparedStatements() {

        MSSQLReportingDriver.PREPARED_STATEMENTS.clear();
    }

    @Test(description = "On SQL Server the attributes of a user must be updated by the row IDs of the locked rows.")
    public void testSetUserClaimValuesUpdatesByRowID() throws UserStoreException {

        Map<String, String> claims = new HashMap<>();
        claims.put(ClaimTestUtil.CLAIM_URI1, UPDATED_GIVEN_NAME);
        claims.put(ClaimTestUtil.CLAIM_URI2, UPDATED_GIVEN_NAME2);
        userStoreManager.setUserClaimValuesWithID(userID, claims, null);

        assertTrue(MSSQLReportingDriver.PREPARED_STATEMENTS.contains(
                JDBCRealmConstants.UPDATE_USER_PROPERTY_BY_ROW_ID_SQL), "Attributes must be updated by the row ID.");
        assertFalse(MSSQLReportingDriver.PREPARED_STATEMENTS.contains(
                        JDBCRealmConstants.UPDATE_USER_PROPERTY_WITH_ID_OPTIMIZED_SQL),
                "Attributes with a locked row must not be updated by the attribute name.");
        assertGivenNames(userID, UPDATED_GIVEN_NAME, UPDATED_GIVEN_NAME2);
        assertGivenNames(otherUserID, GIVEN_NAME, GIVEN_NAME2);
    }

    @Test(description = "An attribute without a locked row must still be updated by the attribute name.",
            dependsOnMethods = "testSetUserClaimValuesUpdatesByRowID")
    public void testUpdatePropertiesWithoutLockedRow() throws Exception {

        Map<String, String> properties = new LinkedHashMap<>();
        properties.put(GIVEN_NAME_ATTRIBUTE, GIVEN_NAME);
        properties.put("attributeWithoutRow", "value");
        Method updateProperties = UniqueIDJDBCUserStoreManager.class.getDeclaredMethod("updateProperties",
                Connection.class, String.class, Map.class, String.class);
        updateProperties.setAccessible(true);
        try (Connection dbConnection = ((UniqueIDJDBCUserStoreManager) userStoreManager).getDBConnection()) {
            updateProperties.invoke(userStoreManager, dbConnection, userID, properties,
                    UserCoreConstants.DEFAULT_PROFILE);
            dbConnection.commit();
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw e;
        }

        assertTrue(MSSQLReportingDriver.PREPARED_STATEMENTS.contains(
                JDBCRealmConstants.UPDATE_USER_PROPERTY_BY_ROW_ID_SQL), "Attributes must be updated by the row ID.");
        assertTrue(MSSQLReportingDriver.PREPARED_STATEMENTS.contains(
                        JDBCRealmConstants.UPDATE_USER_PROPERTY_WITH_ID_OPTIMIZED_SQL),
                "An attribute without a locked row must be updated by the attribute name.");
        Map<String, String> storedProperties = ((UniqueIDJDBCUserStoreManager) userStoreManager)
                .getUserPropertyValuesWithID(userID,
                new String[]{GIVEN_NAME_ATTRIBUTE, "attributeWithoutRow"}, UserCoreConstants.DEFAULT_PROFILE);
        assertEquals(storedProperties.get(GIVEN_NAME_ATTRIBUTE), GIVEN_NAME, "The attribute must be updated.");
        assertNull(storedProperties.get("attributeWithoutRow"), "An update must not add a row.");
    }

    @Test(description = "Every row of an attribute that has several rows must be updated, and the rows kept.")
    public void testSetUserClaimValuesUpdatesEveryRowOfAttribute() throws Exception {

        Map<Integer, String> rowsBefore = getGivenNameRows(duplicateRowUserID);
        assertEquals(rowsBefore.size(), 2, "The given name must have two rows before the update.");

        Map<String, String> claims = new HashMap<>();
        claims.put(ClaimTestUtil.CLAIM_URI1, UPDATED_GIVEN_NAME);
        userStoreManager.setUserClaimValuesWithID(duplicateRowUserID, claims, null);

        assertTrue(MSSQLReportingDriver.PREPARED_STATEMENTS.contains(
                JDBCRealmConstants.UPDATE_USER_PROPERTY_BY_ROW_ID_SQL), "Attributes must be updated by the row ID.");
        Map<Integer, String> rowsAfter = getGivenNameRows(duplicateRowUserID);
        assertEquals(new ArrayList<>(rowsAfter.keySet()), new ArrayList<>(rowsBefore.keySet()),
                "The rows of the attribute and their order must not change.");
        for (Map.Entry<Integer, String> row : rowsAfter.entrySet()) {
            assertEquals(row.getValue(), UPDATED_GIVEN_NAME, "Row " + row.getKey() + " must be updated.");
        }
        assertEquals(getGivenNameRows(otherUserID).values().iterator().next(), GIVEN_NAME,
                "The attribute of another user must not change.");
    }

    @Test(description = "A customised update statement must still be used, after the rows are locked.")
    public void testSetUserClaimValuesWithCustomisedUpdateStatement() throws Exception {

        String customisedSQL = JDBCRealmConstants.UPDATE_USER_PROPERTY_WITH_ID_OPTIMIZED_SQL.replace(" SET ", "  SET ");
        Map<String, String> userStoreProperties = userStoreManager.getRealmConfiguration().getUserStoreProperties();
        String previousSQL = userStoreProperties.put(JDBCRealmConstants.UPDATE_USER_PROPERTY_WITH_ID_OPTIMIZED,
                customisedSQL);
        try {
            Map<String, String> claims = new HashMap<>();
            claims.put(ClaimTestUtil.CLAIM_URI1, UPDATED_GIVEN_NAME);
            userStoreManager.setUserClaimValuesWithID(customisedSQLUserID, claims, null);
        } finally {
            userStoreProperties.put(JDBCRealmConstants.UPDATE_USER_PROPERTY_WITH_ID_OPTIMIZED, previousSQL);
        }

        assertTrue(MSSQLReportingDriver.PREPARED_STATEMENTS.contains(
                        JDBCRealmConstants.SELECT_USER_PROPERTY_ROWS_FOR_UPDATE_WITH_ID_SQL),
                "The rows must still be locked.");
        assertTrue(MSSQLReportingDriver.PREPARED_STATEMENTS.contains(customisedSQL),
                "The customised update statement must be used.");
        assertFalse(MSSQLReportingDriver.PREPARED_STATEMENTS.contains(
                JDBCRealmConstants.UPDATE_USER_PROPERTY_BY_ROW_ID_SQL), "Attributes must not be updated by row ID.");
        assertEquals(getGivenNameRows(customisedSQLUserID).values().iterator().next(), UPDATED_GIVEN_NAME,
                "The attribute must be updated.");
    }

    /**
     * Read the given name rows of a user directly from the database, ordered by the row ID.
     */
    private Map<Integer, String> getGivenNameRows(String userID) throws SQLException, UserStoreException {

        Map<Integer, String> rows = new LinkedHashMap<>();
        try (Connection dbConnection = ((UniqueIDJDBCUserStoreManager) userStoreManager).getDBConnection();
             PreparedStatement prepStmt = dbConnection.prepareStatement("SELECT UM_ID, UM_ATTR_VALUE FROM "
                     + "UM_USER_ATTRIBUTE WHERE UM_USER_ID=(SELECT UM_ID FROM UM_USER WHERE UM_USER_ID=?) AND "
                     + "UM_ATTR_NAME=? ORDER BY UM_ID")) {
            prepStmt.setString(1, userID);
            prepStmt.setString(2, GIVEN_NAME_ATTRIBUTE);
            try (ResultSet resultSet = prepStmt.executeQuery()) {
                while (resultSet.next()) {
                    rows.put(resultSet.getInt(1), resultSet.getString(2));
                }
            }
        }
        return rows;
    }

    private void assertGivenNames(String userID, String givenName, String givenName2) throws UserStoreException {

        Map<String, String> claimValues = userStoreManager.getUserClaimValuesWithID(userID,
                new String[]{ClaimTestUtil.CLAIM_URI1, ClaimTestUtil.CLAIM_URI2}, null);
        assertEquals(claimValues.get(ClaimTestUtil.CLAIM_URI1), givenName, "Unexpected claim value of " + userID);
        assertEquals(claimValues.get(ClaimTestUtil.CLAIM_URI2), givenName2, "Unexpected claim value of " + userID);
    }

    private static Map<String, String> givenNameClaims() {

        Map<String, String> claims = new HashMap<>();
        claims.put(ClaimTestUtil.CLAIM_URI1, GIVEN_NAME);
        claims.put(ClaimTestUtil.CLAIM_URI2, GIVEN_NAME2);
        return claims;
    }

    /**
     * H2 driver that can report the database as SQL Server. It records the statements it prepares, and removes the
     * SQL Server lock hint, which H2 does not support.
     */
    public static class MSSQLReportingDriver extends org.h2.Driver {

        static final List<String> PREPARED_STATEMENTS = new CopyOnWriteArrayList<>();
        private static final String MSSQL_PRODUCT_NAME = "Microsoft SQL Server";
        private static final String UPDATE_LOCK_HINT = " WITH (UPDLOCK)";
        private static volatile boolean reportAsMSSQL;

        /**
         * Set whether the database is reported as SQL Server. Enable it only after the test data is added, as the
         * user store uses SQL Server specific queries to add data to a SQL Server database.
         *
         * @param reportAsMSSQL Whether to report the database as SQL Server.
         */
        static void setReportAsMSSQL(boolean reportAsMSSQL) {

            MSSQLReportingDriver.reportAsMSSQL = reportAsMSSQL;
        }

        @Override
        public Connection connect(String url, Properties info) throws SQLException {

            Connection connection = super.connect(url, info);
            if (connection == null) {
                return null;
            }
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class[]{Connection.class}, (proxy, method, args) -> {
                        if ("prepareStatement".equals(method.getName())) {
                            String sql = (String) args[0];
                            PREPARED_STATEMENTS.add(sql);
                            args[0] = sql.replace(UPDATE_LOCK_HINT, "");
                        }
                        if ("getMetaData".equals(method.getName()) && reportAsMSSQL) {
                            return toMSSQLMetaData(connection.getMetaData());
                        }
                        try {
                            return method.invoke(connection, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }

        private static DatabaseMetaData toMSSQLMetaData(DatabaseMetaData metaData) {

            return (DatabaseMetaData) Proxy.newProxyInstance(DatabaseMetaData.class.getClassLoader(),
                    new Class[]{DatabaseMetaData.class}, (proxy, method, args) -> {
                        if ("getDatabaseProductName".equals(method.getName())) {
                            return MSSQL_PRODUCT_NAME;
                        }
                        try {
                            return method.invoke(metaData, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }
    }
}
