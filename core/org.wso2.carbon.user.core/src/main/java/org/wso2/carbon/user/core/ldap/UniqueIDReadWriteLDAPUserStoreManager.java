/*
 * Copyright (c) 2019-2026, WSO2 LLC. (http://www.wso2.com).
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
package org.wso2.carbon.user.core.ldap;

import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.collections.MapUtils;
import org.apache.commons.lang.ArrayUtils;
import org.apache.commons.lang.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.CarbonConstants;
import org.wso2.carbon.base.MultitenantConstants;
import org.wso2.carbon.context.CarbonContext;
import org.wso2.carbon.user.api.Properties;
import org.wso2.carbon.user.api.Property;
import org.wso2.carbon.user.api.RealmConfiguration;
import org.wso2.carbon.user.core.NotImplementedException;
import org.wso2.carbon.user.core.UserCoreConstants;
import org.wso2.carbon.user.core.UserRealm;
import org.wso2.carbon.user.core.UserStoreClientException;
import org.wso2.carbon.user.core.UserStoreConfigConstants;
import org.wso2.carbon.user.core.UserStoreException;
import org.wso2.carbon.user.core.claim.ClaimManager;
import org.wso2.carbon.user.core.common.Group;
import org.wso2.carbon.user.core.common.RoleContext;
import org.wso2.carbon.user.core.common.User;
import org.wso2.carbon.user.core.common.UserIdResolverCache;
import org.wso2.carbon.user.core.constants.UserCoreErrorConstants;
import org.wso2.carbon.user.core.hybrid.HybridRoleManager;
import org.wso2.carbon.user.core.profile.ProfileConfigurationManager;
import org.wso2.carbon.user.core.tenant.Tenant;
import org.wso2.carbon.user.core.util.DatabaseUtil;
import org.wso2.carbon.user.core.util.JNDIUtil;
import org.wso2.carbon.user.core.util.UserCoreUtil;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.StringTokenizer;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.naming.Name;
import javax.naming.NameAlreadyBoundException;
import javax.naming.NameParser;
import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.BasicAttribute;
import javax.naming.directory.BasicAttributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InvalidAttributeIdentifierException;
import javax.naming.directory.InvalidAttributeValueException;
import javax.naming.directory.NoSuchAttributeException;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import javax.sql.DataSource;

import static org.wso2.carbon.user.core.UserStoreConfigConstants.DEFAULT_CONNECTION_RETRY_COUNT;
import static org.wso2.carbon.user.core.UserStoreConfigConstants.GROUP_ID_ATTRIBUTE;
import static org.wso2.carbon.user.core.UserStoreConfigConstants.RESOLVE_USER_ID_FROM_USER_NAME_CACHE_NAME;
import static org.wso2.carbon.user.core.UserStoreConfigConstants.RESOLVE_USER_NAME_FROM_UNIQUE_USER_ID_CACHE_NAME;
import static org.wso2.carbon.user.core.UserStoreConfigConstants.RESOLVE_USER_NAME_FROM_USER_ID_CACHE_NAME;
import static org.wso2.carbon.user.core.UserStoreConfigConstants.RESOLVE_USER_UNIQUE_ID_FROM_USER_NAME_CACHE_NAME;
import static org.wso2.carbon.user.core.constants.UserCoreErrorConstants.ErrorMessages.ERROR_CODE_DUPLICATE_WHILE_WRITING_TO_DATABASE;
import static org.wso2.carbon.user.core.constants.UserCoreErrorConstants.ErrorMessages.ERROR_CODE_USER_ALREADY_EXISTS;
import static org.wso2.carbon.user.core.constants.UserCoreErrorConstants.ErrorMessages.ERROR_EMPTY_GROUP_ID;
import static org.wso2.carbon.user.core.constants.UserCoreErrorConstants.ErrorMessages.ERROR_EMPTY_GROUP_NAME;
import static org.wso2.carbon.user.core.constants.UserCoreErrorConstants.ErrorMessages.ERROR_NO_GROUP_FOUND_WITH_ID;
import static org.wso2.carbon.user.core.constants.UserStoreUIConstants.DataCategory.CONNECTION;
import static org.wso2.carbon.user.core.constants.UserStoreUIConstants.DataCategory.GROUP;
import static org.wso2.carbon.user.core.constants.UserStoreUIConstants.DataCategory.USER;
import static org.wso2.carbon.user.core.constants.UserStoreUIConstants.DataImportance.FALSE;
import static org.wso2.carbon.user.core.constants.UserStoreUIConstants.DataImportance.TRUE;
import static org.wso2.carbon.user.core.constants.UserStoreUIConstants.DataTypes.BOOLEAN;
import static org.wso2.carbon.user.core.constants.UserStoreUIConstants.DataTypes.NUMBER;
import static org.wso2.carbon.user.core.constants.UserStoreUIConstants.DataTypes.STRING;
import static org.wso2.carbon.user.core.ldap.LDAPConstants.USER_ID_ATTRIBUTE;

/**
 * This class is capable of get connected to an external or internal LDAP based user store in
 * read/write mode. Create, Update, Delete users and groups are supported.
 */
public class UniqueIDReadWriteLDAPUserStoreManager extends UniqueIDReadOnlyLDAPUserStoreManager {

    public static final String PASSWORD_HASH_METHOD = UserStoreConfigConstants.passwordHashMethod;
    public static final String ATTR_NAME_CN = "cn";
    public static final String ATTR_NAME_SN = "sn";
    protected static final String KRB5_PRINCIPAL_NAME_ATTRIBUTE = "krb5PrincipalName";
    protected static final String KRB5_KEY_VERSION_NUMBER_ATTRIBUTE = "krb5KeyVersionNumber";
    protected static final String EMPTY_ATTRIBUTE_STRING = "";
    protected static final String EQUAL_SIGN = "=";
    private static final String MULTI_ATTRIBUTE_SEPARATOR_DESCRIPTION =
            "This is the separator for multiple claim " + "values";

    private static final String MULTI_ATTRIBUTE_SEPARATOR = "MultiAttributeSeparator";
    private static final List<Property> UNIQUE_ID_RW_LDAP_UM_ADVANCED_PROPERTIES = new ArrayList<>();
    private static final String LDAPConnectionTimeout = "LDAPConnectionTimeout";
    private static final String LDAPConnectionTimeoutDescription = "LDAP Connection Timeout";
    private static final String readTimeout = "ReadTimeout";
    private static final String readTimeoutDescription =
            "Configure this to define the read timeout for LDAP " + "operations";
    private static final String RETRY_ATTEMPTS = "RetryAttempts";
    private static final String LDAPBinaryAttributesDescription =
            "Configure this to define the LDAP binary attributes " + "seperated by a space. Ex:mpegVideo mySpecialKey";

    /* To track whether this is the first time startup of the server. */
    protected static boolean isFirstStartup = true;
    private static Log logger = LogFactory.getLog(UniqueIDReadWriteLDAPUserStoreManager.class);
    private static Log log = LogFactory.getLog(UniqueIDReadWriteLDAPUserStoreManager.class);
    private static final String BULK_IMPORT_SUPPORT = "BulkImportSupported";

    protected Random random = new Random();

    protected boolean kdcEnabled = false;

    static {
        setAdvancedProperties();
    }

    public UniqueIDReadWriteLDAPUserStoreManager() {

    }

    public UniqueIDReadWriteLDAPUserStoreManager(RealmConfiguration realmConfig, Map<String, Object> properties,
            ClaimManager claimManager, ProfileConfigurationManager profileManager, UserRealm realm, Integer tenantId)
            throws UserStoreException {

        super(realmConfig, properties, claimManager, profileManager, realm, tenantId, true);

        if (log.isDebugEnabled()) {
            log.debug("Read-Write UserStoreManager initialization started " + System.currentTimeMillis());
        }

        this.realmConfig = realmConfig;
        this.claimManager = claimManager;
        this.userRealm = realm;
        this.tenantId = tenantId;
        this.kdcEnabled = UserCoreUtil.isKdcEnabled(realmConfig);

        checkRequiredUserStoreConfigurations();

        dataSource = (DataSource) properties.get(UserCoreConstants.DATA_SOURCE);
        if (dataSource == null) {
            // avoid returning null
            dataSource = DatabaseUtil.getRealmDataSource(realmConfig);
        }
        if (dataSource == null) {
            throw new UserStoreException("Data Source is null");
        }
        properties.put(UserCoreConstants.DATA_SOURCE, dataSource);

        UniqueIDReadWriteLDAPUserStoreManager.isFirstStartup = (Boolean) properties
                .get(UserCoreConstants.FIRST_STARTUP_CHECK);

        // hybrid role manager used if only users needs to be read-written.
        hybridRoleManager = new HybridRoleManager(dataSource, tenantId, realmConfig, userRealm);

        // obtain the ldap connection source that was created in
        // DefaultRealmService.
        this.connectionSource = (LDAPConnectionContext) properties.get(UserCoreConstants.LDAP_CONNECTION_SOURCE);

        if (connectionSource == null) {
            connectionSource = new LDAPConnectionContext(realmConfig);
        }

        DirContext dirContext = null;
        try {
            dirContext = connectionSource.getContext();
            log.info("LDAP connection created successfully in read-write mode");
        } catch (Exception e) {
            // Skipped to throw a UserStoreException and log the error message in-order to successfully initiate and
            // create the user-store object.
            log.error("Cannot create connection to LDAP server. Connection URL: " + realmConfig
                    .getUserStoreProperty(LDAPConstants.CONNECTION_URL) + " Error message: " + e.getMessage());
        } finally {
            JNDIUtil.closeContext(dirContext);
        }
        this.userRealm = realm;
        //persist domain
        this.persistDomain();
        doInitialSetup();
        if (realmConfig.isPrimary() && StringUtils.isBlank(realmConfig.getAssociatedOrganizationUUID())) {
            addInitialAdminData(Boolean.parseBoolean(realmConfig.getAddAdmin()), !isInitSetupDone());
        }
        /*
         * Initialize user roles cache as implemented in AbstractUserStoreManager
         */
        initUserRolesCache();

        initUserCache();

        if (log.isDebugEnabled()) {
            log.debug("Read-Write UserStoreManager initialization ended " + System.currentTimeMillis());
        }
    }

    /**
     * This constructor is not used. So not applying the changes done to above constructor.
     *
     * @param realmConfig
     * @param claimManager
     * @param profileManager
     * @throws UserStoreException
     */
    public UniqueIDReadWriteLDAPUserStoreManager(RealmConfiguration realmConfig, ClaimManager claimManager,
            ProfileConfigurationManager profileManager) throws UserStoreException {

        super(realmConfig, claimManager, profileManager);
    }

    @Override
    public boolean isReadOnly() {
        return false;
    }

    /**
     * @return
     */
    protected String getRealmName() {

        // First check whether realm name is defined in the configuration
        String defaultRealmName = this.realmConfig
                .getUserStoreProperty(UserCoreConstants.RealmConfig.DEFAULT_REALM_NAME);

        if (defaultRealmName != null) {
            return defaultRealmName;
        }

        // If not build the realm name from the search base.
        // Here the realm name will be a concatenation of dc components in the
        // search base.
        String searchBase = this.realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);

        String[] domainComponents = searchBase.split("dc=");

        StringBuilder builder = new StringBuilder();

        for (String dc : domainComponents) {
            if (!dc.contains("=")) {
                String trimmedDc = dc.trim();
                if (trimmedDc.endsWith(",")) {
                    builder.append(trimmedDc.replace(',', '.'));
                } else {
                    builder.append(trimmedDc);
                }
            }
        }

        return builder.toString().toUpperCase(Locale.ENGLISH);
    }

    @Override
    public void doAddUser(String userName, Object credential, String[] roleList, Map<String, String> claims,
            String profileName) throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doAddUser(String userName, Object credential, String[] roleList, Map<String, String> claims,
            String profileName, boolean requirePasswordChange) throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public User doAddUserWithID(String userName, Object credential, String[] roleList, Map<String, String> claims,
            String profileName, boolean requirePasswordChange) throws UserStoreException {

        String userID = getUniqueUserID();
        // Update location claim with new User ID.
        updateLocationClaimWithUserId(userID, claims);
        persistUser(userID, userName, credential, roleList, claims);

        if (isUserIdGeneratedByUserStore(userName, claims)) {
            //If the userId attribute is immutable then we need to retrieve the userId from the user store.
            return getUser(null, userName);
        }
        return getUser(userID, userName);

    }

    @Override
    protected boolean isUserIdGeneratedByUserStore(String userID, Map<String, String> userAttributes) {

        String immutableAttributesProperty = Optional.ofNullable(realmConfig
                .getUserStoreProperty(UserStoreConfigConstants.immutableAttributes)).orElse("");

        String[] immutableAttributes = StringUtils.split(immutableAttributesProperty, ",");
        String userIdProperty = realmConfig.getUserStoreProperty(USER_ID_ATTRIBUTE);

        return ArrayUtils.contains(immutableAttributes, userIdProperty);
    }

    /**
     * This method persists the user information in the user store.
     */
    protected void persistUser(String userID, String userName, Object credential, String[] roleList,
            Map<String, String> claims) throws UserStoreException {

        /* getting search base directory context */
        DirContext dirContext = getSearchBaseDirectoryContext();

        /* getting add user basic attributes */
        BasicAttributes basicAttributes = getAddUserBasicAttributes(userName);

        BasicAttribute userPassword = new BasicAttribute("userPassword");
        String passwordHashMethod = this.realmConfig.getUserStoreProperty(PASSWORD_HASH_METHOD);
        if (passwordHashMethod == null) {
            passwordHashMethod = realmConfig.getUserStoreProperty("passwordHashMethod");
        }
        byte[] passwordToStore = UserCoreUtil.getPasswordToStore(credential, passwordHashMethod, kdcEnabled);
        userPassword.add(passwordToStore);
        basicAttributes.put(userPassword);

        /* setting claims */
        setUserClaimsWithID(claims, basicAttributes, userID, userName);

        Name compoundName;
        try {

            NameParser ldapParser = dirContext.getNameParser("");
            compoundName = ldapParser
                    .parse(realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_ATTRIBUTE) + "="
                            + escapeSpecialCharactersForDN(userName));

            if (log.isDebugEnabled()) {
                log.debug("Binding user: " + compoundName);
            }
            dirContext.bind(compoundName, null, basicAttributes);
        } catch (NamingException e) {
            String errorMessage = "Cannot access the directory context or " + "user already exists in the system for user :"
                    + userName;

            if (e instanceof NameAlreadyBoundException) {
                // If concurrent requests with the same username bypass the existing user validation check, it can throw
                // a NameAlreadyBoundException. It should be caught and rethrown with the appropriate error code.
                errorMessage = ERROR_CODE_USER_ALREADY_EXISTS.getCode() + " - " +
                        String.format(ERROR_CODE_USER_ALREADY_EXISTS.getMessage(), "");
                throw new UserStoreException(errorMessage, ERROR_CODE_USER_ALREADY_EXISTS.getCode(), e);
            } else {
                log.error("Failed to persist user: " + userName + ". Error: " + e.getMessage());
                throw new UserStoreException(errorMessage, e);
            }
        } finally {
            JNDIUtil.closeContext(dirContext);
            // Clearing password byte array
            UserCoreUtil.clearSensitiveBytes(passwordToStore);
        }

        if (roleList != null && roleList.length > 0) {
            try {
                if (isUserIdGeneratedByUserStore(userID, claims)) {
                    String userIdAttribute = realmConfig.getUserStoreProperty(USER_ID_ATTRIBUTE);
                    Attributes userAttributes = dirContext.getAttributes(compoundName, new String[]{userIdAttribute});
                    userID = resolveLdapAttributeValue(userAttributes.get(userIdAttribute).get());
                }
                /* update the user roles */
                doUpdateRoleListOfUserWithID(userID, null, roleList);
                if (log.isDebugEnabled()) {
                    log.debug("Roles are added for user with user ID : " + userID + " successfully.");
                }
            } catch (UserStoreException | NamingException e) {
                String errorMessage =
                        "User is added. But error while updating role list of user with user ID : " + userID;
                if (log.isDebugEnabled()) {
                    log.debug(errorMessage, e);
                }
                throw new UserStoreException(errorMessage, e);
            }
        }
    }

    /**
     * Sets the set of claims provided at adding users.
     *
     * @param claims          claims.
     * @param basicAttributes Basic Attributes.
     * @param userID          user ID.
     * @param userName        user name.
     * @throws UserStoreException User Store Exception.
     */
    protected void setUserClaimsWithID(Map<String, String> claims, BasicAttributes basicAttributes, String userID,
            String userName) throws UserStoreException {

        BasicAttribute claim;
        if (log.isDebugEnabled()) {
            log.debug("Processing user claims.");
        }
        /*
         * we keep boolean values to know whether compulsory attributes 'sn' and 'cn' are set during
         * setting claims.
         */
        boolean isSNExists = false;
        boolean isCNExists = false;
        String immutableAttributesProperty = Optional.ofNullable(realmConfig
                .getUserStoreProperty(UserStoreConfigConstants.immutableAttributes)).orElse(StringUtils.EMPTY);
        String[] immutableAttributes = StringUtils.split(immutableAttributesProperty, ",");

        if (claims != null) {
            for (Map.Entry<String, String> entry : claims.entrySet()) {
                /*
                 * LDAP does not allow for empty values. If an attribute has a value it’s stored
                 * with the entry, otherwise it is not. Hence needs to check for empty values before
                 * storing the attribute.
                 */
                if (EMPTY_ATTRIBUTE_STRING.equals(entry.getValue())) {
                    continue;
                }
                // needs to get attribute name from claim mapping
                String claimURI = entry.getKey();

                if (log.isDebugEnabled()) {
                    log.debug("Claim URI: " + claimURI);
                }

                String attributeName;
                try {
                    attributeName = getClaimAtrribute(claimURI, userName, null);
                } catch (org.wso2.carbon.user.api.UserStoreException e) {
                    String errorMessage = "Error in obtaining claim mapping.";
                    throw new UserStoreException(errorMessage, e);
                }

                if (ATTR_NAME_CN.equals(attributeName)) {
                    isCNExists = true;
                } else if (ATTR_NAME_SN.equals(attributeName)) {
                    isSNExists = true;
                }

                //Skip in case of immutable attribute passing via the claim map
                if (StringUtils.isNotBlank(attributeName)  &&
                        ArrayUtils.contains(immutableAttributes, attributeName)) {
                    if (log.isDebugEnabled()) {
                        log.debug("Skipped Immutable attribute: " + attributeName);
                    }
                    continue;
                }

                if (log.isDebugEnabled()) {
                    log.debug("Mapped attribute: " + attributeName);
                    log.debug("Attribute value: " + claims.get(entry.getKey()));
                }
                claim = new BasicAttribute(attributeName);
                claim.add(claims.get(entry.getKey()));
                basicAttributes.put(claim);
            }
        }
        // Add userID attribute.
        String userIDAttribute = realmConfig.getUserStoreProperty(USER_ID_ATTRIBUTE);
        //Skipping if the userId attribute is a immutable attribute
        if (StringUtils.isNotBlank(userIDAttribute) &&
                !ArrayUtils.contains(immutableAttributes, userIDAttribute)) {
            claim = new BasicAttribute(userIDAttribute);
            claim.add(userID);
            basicAttributes.put(claim);
        }

        if (log.isDebugEnabled()) {
            log.debug("Mapped attribute: " + userIDAttribute);
            log.debug("Attribute value: " + userID);
        }

        // If required attributes cn, sn are not set during claim mapping,
        // set them as user names
        if (!isCNExists) {
            BasicAttribute cn = new BasicAttribute("cn");
            cn.add(userName);
            basicAttributes.put(cn);
        }

        if (!isSNExists) {
            BasicAttribute sn = new BasicAttribute("sn");
            sn.add(userName);
            basicAttributes.put(sn);
        }
    }

    /**
     * Returns the directory context for the user search base
     *
     * @return DirContext.
     * @throws NamingException
     * @throws UserStoreException
     */
    protected DirContext getSearchBaseDirectoryContext() throws UserStoreException {

        DirContext mainDirContext = this.connectionSource.getContext();
        // assume first search base in case of multiple definitions
        String searchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE).split("#")[0];
        try {
            return (DirContext) mainDirContext.lookup(escapeDNForSearch(searchBase));
        } catch (NamingException e) {
            String errorMessage = "Can not access the directory context or" + "user already exists in the system";
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeContext(mainDirContext);
        }
    }

    /**
     * Returns a BasicAttributes object with basic required attributes
     *
     * @param userName
     * @return BasicAttributes
     */
    protected BasicAttributes getAddUserBasicAttributes(String userName) {

        BasicAttributes basicAttributes = new BasicAttributes(true);
        String userEntryObjectClassProperty = realmConfig.getUserStoreProperty(LDAPConstants.USER_ENTRY_OBJECT_CLASS);
        BasicAttribute objectClass = new BasicAttribute(LDAPConstants.OBJECT_CLASS_NAME);
        String[] objectClassHierarchy = userEntryObjectClassProperty.split("/");
        for (String userObjectClass : objectClassHierarchy) {
            if (userObjectClass != null && !userObjectClass.trim().equals("")) {
                objectClass.add(userObjectClass.trim());
            }
        }
        // If KDC is enabled we have to set KDC specific object classes also
        if (kdcEnabled) {
            // Add Kerberos specific object classes
            objectClass.add("krb5principal");
            objectClass.add("krb5kdcentry");
            objectClass.add("subschema");
        }
        basicAttributes.put(objectClass);
        BasicAttribute userNameAttribute = new BasicAttribute(
                realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_ATTRIBUTE));
        userNameAttribute.add(userName);
        basicAttributes.put(userNameAttribute);

        if (kdcEnabled) {
            CarbonContext cc = CarbonContext.getThreadLocalCarbonContext();
            if (cc != null) {
                String tenantDomainName = cc.getTenantDomain();
                if (!MultitenantConstants.SUPER_TENANT_DOMAIN_NAME.equals(tenantDomainName)) {
                    userName = userName + UserCoreConstants.PRINCIPAL_USERNAME_SEPARATOR + tenantDomainName;
                } else {
                    userName = userName + UserCoreConstants.PRINCIPAL_USERNAME_SEPARATOR
                            + MultitenantConstants.SUPER_TENANT_DOMAIN_NAME;
                }
            }

            String principal = userName + "@" + this.getRealmName();

            BasicAttribute principalAttribute = new BasicAttribute(KRB5_PRINCIPAL_NAME_ATTRIBUTE);
            principalAttribute.add(principal);
            basicAttributes.put(principalAttribute);

            BasicAttribute versionNumberAttribute = new BasicAttribute(KRB5_KEY_VERSION_NUMBER_ATTRIBUTE);
            versionNumberAttribute.add("0");
            basicAttributes.put(versionNumberAttribute);
        }
        return basicAttributes;
    }

    @Override
    public void doDeleteUser(String userName) throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doDeleteUserWithID(String userID) throws UserStoreException {

        boolean debug = log.isDebugEnabled();
        if (debug) {
            log.debug("Deleting user: " + userID);
        }
        String userName = doGetUserNameFromUserID(userID);
        // delete user from LDAP group if read-write enabled.
        String userNameAttribute = realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_ATTRIBUTE);
        String searchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_SEARCH_FILTER);
        searchFilter = searchFilter.replace("?", escapeSpecialCharactersForFilter(userName));
        String[] returningUserAttributes = new String[] { userNameAttribute };

        DirContext mainDirContext = this.connectionSource.getContext();

        NamingEnumeration<SearchResult> userResults = searchInUserBase(searchFilter, returningUserAttributes,
                SearchControls.SUBTREE_SCOPE, mainDirContext);
        NamingEnumeration<SearchResult> groupResults = null;

        DirContext subDirContext = null;
        try {
            SearchResult userResult = null;
            String userDN = null;
            // Here we assume only one user.
            while (userResults.hasMore()) {
                userResult = userResults.next();
                userDN = userResult.getName();
                log.debug("User DN: " + userDN);
            }

            // LDAP roles of user to delete the mapping

            List<String> roles = new ArrayList<>();
            String[] externalRoles = doGetExternalRoleListOfUserWithID(userID, "*");
            roles.addAll(Arrays.asList(externalRoles));
            if (isSharedGroupEnabled()) {
                String[] sharedRoles = doGetSharedRolesListOfUser(userName, null, "*");
                if (sharedRoles != null) {
                    roles.addAll(Arrays.asList(sharedRoles));
                }
            }
            String[] rolesOfUser = roles.toArray(new String[0]);

            if (rolesOfUser.length != 0) {

                String[] returningGroupAttributes = new String[] {
                        realmConfig.getUserStoreProperty(LDAPConstants.MEMBERSHIP_ATTRIBUTE)
                };
                for (String role : rolesOfUser) {

                    RoleContext context = createRoleContext(role);
                    String searchBase = ((LDAPRoleContext) context).getSearchBase();
                    searchFilter = ((LDAPRoleContext) context).getSearchFilter();
                    role = context.getRoleName();

                    if (role.contains(CarbonConstants.DOMAIN_SEPARATOR)) {
                        role = (role.split(CarbonConstants.DOMAIN_SEPARATOR))[1];
                    }
                    String grpSearchFilter = searchFilter.replace("?", escapeSpecialCharactersForFilter(role));
                    groupResults = searchInGroupBase(grpSearchFilter, returningGroupAttributes,
                            SearchControls.SUBTREE_SCOPE, mainDirContext, searchBase);
                    SearchResult groupResult = null;
                    while (groupResults.hasMore()) {
                        groupResult = groupResults.next();
                    }
                    if (isOnlyUserInRole(userDN, groupResult) && !emptyRolesAllowed) {
                        String errorMessage =
                                "User: " + userName + " is the only user " + "in " + role + "." + "There should be at "
                                        + "least one user" + " in the role. Hence can" + " not delete the user.";
                        throw new UserStoreException(errorMessage);
                    }
                }
                // Delete role list.
                doUpdateRoleListOfUserWithID(userID, rolesOfUser, new String[] {});
            }

            // Delete user entry if it exist.
            if (userResult != null && userResult.getAttributes().get(userNameAttribute).get().toString().toLowerCase()
                    .equals(userName.toLowerCase())) {
                if (log.isDebugEnabled()) {
                    log.debug("Deleting " + userDN + " with search base " + userSearchBase);
                }
                subDirContext = (DirContext) mainDirContext.lookup(escapeDNForSearch(userSearchBase));
                subDirContext.destroySubcontext(userDN);
            }
            removeFromUserCache(userName);
        } catch (NamingException e) {
            String errorMessage = "Error occurred while deleting the user : " + userName;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(groupResults);
            JNDIUtil.closeNamingEnumeration(userResults);
            JNDIUtil.closeContext(subDirContext);
            JNDIUtil.closeContext(mainDirContext);
        }
    }

    private String[] doGetSharedRolesListOfUser(String userName, String tenantDomain, String filter)
            throws UserStoreException {
        // Get the effective search base
        String searchBase = this.getEffectiveSearchBase(true);
        if (tenantDomain != null && tenantDomain.trim().length() > 0) {
            if (!MultitenantConstants.SUPER_TENANT_DOMAIN_NAME.equalsIgnoreCase(tenantDomain.trim())) {
                String groupNameAttributeName = realmConfig
                        .getUserStoreProperty(LDAPConstants.SHARED_TENANT_NAME_ATTRIBUTE);
                if (groupNameAttributeName == null || groupNameAttributeName.trim().length() == 0) {
                    groupNameAttributeName = "ou";
                }
                searchBase = groupNameAttributeName + "=" + tenantDomain + "," + searchBase;
            }
        }
        return getLDAPRoleListOfUser(userName, filter, searchBase, true);
    }

    @Override
    public void doUpdateCredential(String userName, Object newCredential, Object oldCredential)
            throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doUpdateCredentialWithID(String userID, Object newCredential, Object oldCredential)
            throws UserStoreException {

        String userName = doGetUserNameFromUserID(userID);
        DirContext dirContext = this.connectionSource.getContext();
        DirContext subDirContext = null;
        // first search the existing user entry.
        String searchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        String searchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_SEARCH_FILTER);
        searchFilter = searchFilter.replace("?", escapeSpecialCharactersForFilter(userName));

        SearchControls searchControls = new SearchControls();
        searchControls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        searchControls.setReturningAttributes(new String[] { "userPassword" });

        NamingEnumeration<SearchResult> namingEnumeration = null;
        NamingEnumeration passwords = null;

        try {
            namingEnumeration = dirContext.search(escapeDNForSearch(searchBase), searchFilter, searchControls);
            // here we assume only one user
            SearchResult searchResult = null;
            String passwordHashMethod = realmConfig.getUserStoreProperty(PASSWORD_HASH_METHOD);
            if (passwordHashMethod == null) {
                passwordHashMethod = realmConfig.getUserStoreProperty("passwordHashMethod");
            }
            while (namingEnumeration.hasMore()) {
                searchResult = namingEnumeration.next();

                String dnName = searchResult.getName();
                subDirContext = (DirContext) dirContext.lookup(escapeDNForSearch(searchBase));

                byte[] passwordToStore = UserCoreUtil.getPasswordToStore(newCredential, passwordHashMethod, kdcEnabled);
                try {
                    Attribute passwordAttribute = new BasicAttribute("userPassword");
                    passwordAttribute.add(passwordToStore);
                    BasicAttributes basicAttributes = new BasicAttributes(true);
                    basicAttributes.put(passwordAttribute);
                    subDirContext.modifyAttributes(dnName, DirContext.REPLACE_ATTRIBUTE, basicAttributes);
                } finally {
                    // Clearing password bytes
                    UserCoreUtil.clearSensitiveBytes(passwordToStore);
                }
            }
            // we check whether both carbon admin entry and ldap connection
            // entry are the same
            if (searchResult.getNameInNamespace()
                    .equals(realmConfig.getUserStoreProperty(LDAPConstants.CONNECTION_NAME))) {
                this.connectionSource.updateCredential(newCredential);
            }

        } catch (NamingException e) {
            String errorMessage = "Can not access the directory service for user : " + userName;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(passwords);
            JNDIUtil.closeNamingEnumeration(namingEnumeration);
            JNDIUtil.closeContext(subDirContext);
            JNDIUtil.closeContext(dirContext);
        }
    }

    @Override
    public void doUpdateCredentialByAdmin(String userName, Object newCredential) throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doUpdateCredentialByAdminWithID(String userID, Object newCredential) throws UserStoreException {

        String userName = doGetUserNameFromUserID(userID);
        DirContext dirContext = this.connectionSource.getContext();
        DirContext subDirContext = null;
        // first search the existing user entry.
        String searchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        String searchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_SEARCH_FILTER);
        searchFilter = searchFilter.replace("?", escapeSpecialCharactersForFilter(userName));

        SearchControls searchControls = new SearchControls();
        searchControls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        searchControls.setReturningAttributes(new String[] { "userPassword" });

        NamingEnumeration<SearchResult> namingEnumeration = null;
        NamingEnumeration passwords = null;

        try {
            namingEnumeration = dirContext.search(escapeDNForSearch(searchBase), searchFilter, searchControls);
            // There can be only only on user.
            SearchResult searchResult = null;
            while (namingEnumeration.hasMore()) {
                searchResult = namingEnumeration.next();
                String passwordHashMethod = realmConfig.getUserStoreProperty(PASSWORD_HASH_METHOD);
                if (passwordHashMethod == null) {
                    passwordHashMethod = realmConfig.getUserStoreProperty("passwordHashMethod");
                }
                if (!UserCoreConstants.RealmConfig.PASSWORD_HASH_METHOD_PLAIN_TEXT.
                        equalsIgnoreCase(passwordHashMethod)) {
                    Attributes attributes = searchResult.getAttributes();
                    Attribute userPassword = attributes.get("userPassword");
                    // When admin changes other user passwords he do not have to
                    // provide the old password. Here it is only possible to have one password, if there
                    // are more every one should match with the given old password
                    passwords = userPassword.getAll();
                    if (passwords.hasMore()) {
                        byte[] byteArray = (byte[]) passwords.next();
                        String password = new String(byteArray);

                        if (password.startsWith("{")) {
                            passwordHashMethod = password.substring(password.indexOf('{') + 1, password.indexOf('}'));
                        }
                    }
                }

                String dnName = searchResult.getName();
                subDirContext = (DirContext) dirContext.lookup(escapeDNForSearch(searchBase));

                byte[] passwordToStore = UserCoreUtil.getPasswordToStore(newCredential, passwordHashMethod, kdcEnabled);
                try {
                    Attribute passwordAttribute = new BasicAttribute("userPassword");
                    passwordAttribute.add(passwordToStore);
                    BasicAttributes basicAttributes = new BasicAttributes(true);
                    basicAttributes.put(passwordAttribute);
                    subDirContext.modifyAttributes(dnName, DirContext.REPLACE_ATTRIBUTE, basicAttributes);
                } finally {
                    // Clearing password bytes
                    UserCoreUtil.clearSensitiveBytes(passwordToStore);
                }
            }
            // we check whether both carbon admin entry and ldap connection
            // entry are the same
            if (searchResult.getNameInNamespace()
                    .equals(realmConfig.getUserStoreProperty(LDAPConstants.CONNECTION_NAME))) {
                this.connectionSource.updateCredential(newCredential);
            }

        } catch (NamingException e) {
            String errorMessage = "Can not access the directory service for user : " + userName;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(passwords);
            JNDIUtil.closeNamingEnumeration(namingEnumeration);
            JNDIUtil.closeContext(subDirContext);
            JNDIUtil.closeContext(dirContext);
        }
    }

    @Override
    public Map<String, String> getProperties(Tenant tenant) throws UserStoreException {

        Map<String, String> existingProperties = this.realmConfig.getUserStoreProperties();
        String tenantSuffix = getTenantSuffix(tenant.getDomain());
        String propertyName;
        Map<String, String> newProperties = new HashMap<>();
        for (Map.Entry<String, String> iter : existingProperties.entrySet()) {
            propertyName = iter.getKey();
            if (propertyName.equals(LDAPConstants.USER_SEARCH_BASE)) {
                newProperties.put(propertyName, tenantSuffix);
            } else {
                newProperties.put(propertyName, iter.getValue());
            }
        }
        return newProperties;
    }

    /**
     * @param domain
     * @return
     */
    private String getTenantSuffix(String domain) {

        // here we use a simple algorithm by splitting the domain with .
        String[] domainParts = domain.split("\\.");
        StringBuilder suffixName = new StringBuilder();
        for (String domainPart : domainParts) {
            suffixName.append(",dc=").append(domainPart);
        }
        return suffixName.toString().replaceFirst(",", "");
    }

    @Override
    public void doSetUserClaimValues(String userName, Map<String, String> claims, String profileName)
            throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doSetUserClaimValues(String userName, Map<String, List<String>> multiValuedClaimsToAdd,
                                     Map<String, List<String>> multiValuedClaimsToDelete,
                                     Map<String, List<String>> claimsExcludingMultiValuedClaims,
                                     String profileName) throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    protected void doSetUserAttribute(String userName, String attributeName, String value, String profileName)
            throws UserStoreException {

        // Get the LDAP Directory context.
        DirContext dirContext = this.connectionSource.getContext();
        DirContext subDirContext = null;
        // Search the relevant user entry by user name.
        String userSearchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        String userSearchFilter = realmConfig
                .getUserStoreProperty(LDAPConstants.USER_NAME_SEARCH_FILTER);
        // If user name contains domain name, remove domain name.
        String[] userNames = userName.split(CarbonConstants.DOMAIN_SEPARATOR);

        if (userNames.length > 1) {
            userName = userNames[1];
        }

        userSearchFilter = userSearchFilter.replace("?", escapeSpecialCharactersForFilter(userName));

        SearchControls searchControls = new SearchControls();
        searchControls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        searchControls.setReturningAttributes(null);

        NamingEnumeration<SearchResult> returnedResultList = null;
        String returnedUserEntry = null;

        try {
            returnedResultList = dirContext.search(escapeDNForSearch(userSearchBase), userSearchFilter, searchControls);
            // Assume only one user is returned from the search.
            returnedUserEntry = returnedResultList.next().getName();

        } catch (NamingException e) {
            String errorMessage = "Results could not be retrieved from the directory context for user : " + userName;

            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }

            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(returnedResultList);
        }

        try {
            Attributes updatedAttributes = new BasicAttributes(true);
            // If there is no attribute for profile configuration in LDAP, skip updating it.
            Attribute currentUpdatedAttribute = new BasicAttribute(attributeName);
            // If updated attribute value is null, remove its values.
            if (EMPTY_ATTRIBUTE_STRING.equals(value)) {
                currentUpdatedAttribute.clear();
            } else {
                if (attributeName.equals("uid") || attributeName.equals("sn")) {
                    currentUpdatedAttribute.add(value);
                } else {
                    String userAttributeSeparator = ",";
                    String claimSeparator = realmConfig.getUserStoreProperty(MULTI_ATTRIBUTE_SEPARATOR);

                    if (claimSeparator != null && !claimSeparator.trim().isEmpty()) {
                        userAttributeSeparator = claimSeparator;
                    }

                    if (value.contains(userAttributeSeparator)) {
                        StringTokenizer st = new StringTokenizer(value, userAttributeSeparator);

                        while (st.hasMoreElements()) {
                            String newVal = st.nextElement().toString();

                            if (newVal != null && newVal.trim().length() > 0) {
                                currentUpdatedAttribute.add(newVal.trim());
                            }
                        }
                    } else {
                        currentUpdatedAttribute.add(value);
                    }

                }
            }
            updatedAttributes.put(currentUpdatedAttribute);

            // Update the attributes in the relevant entry of the directory store.
            subDirContext = (DirContext) dirContext.lookup(escapeDNForSearch(userSearchBase));
            subDirContext.modifyAttributes(returnedUserEntry, DirContext.REPLACE_ATTRIBUTE,
                    updatedAttributes);
        } catch (Exception e) {
            handleException(e, userName);
        } finally {
            JNDIUtil.closeContext(subDirContext);
            JNDIUtil.closeContext(dirContext);
        }
    }

    @Override
    protected void doSetUserAttributes(String userName, Map<String, String> processedClaimAttributes,
                                       String profileName) throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    protected void doSetUserAttributes(String userID, Map<String, List<String>> claimAttributesToAdd,
                                       Map<String, List<String>> claimAttributesToDelete,
                                       Map<String, List<String>> claimAttributesToReplace, String profileName)
            throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    protected void doSetUserAttributesWithID(String userID, Map<String, String> processedClaimAttributes,
                                             String profileName) throws UserStoreException {

        String givenUserID = userID;
        // Get the LDAP Directory context.
        DirContext dirContext = this.connectionSource.getContext();
        DirContext subDirContext = null;
        // Search the relevant user entry by user name.
        String userSearchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        String userSearchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_ID_SEARCH_FILTER);
        String userIDAttribute = realmConfig.getUserStoreProperty(USER_ID_ATTRIBUTE);

        if (log.isDebugEnabled()) {
            log.debug(String.format(
                    "Starting attribute update. userSearchBase: %s, userSearchFilter: %s, userIDAttribute: %s",
                    userSearchBase, userSearchFilter, userIDAttribute));
        }

        userSearchFilter = userSearchFilter.replaceAll(LDAPConstants.UID_EXACT_MATCH, userIDAttribute);

        if (OBJECT_GUID.equalsIgnoreCase(userIDAttribute) && isBinaryUserAttribute(userIDAttribute)) {
            userID = transformUUIDToObjectGUID(userID);
            userSearchFilter = userSearchFilter.replace("?", userID);
        } else {
            userSearchFilter = userSearchFilter.replace("?", escapeSpecialCharactersForFilter(userID));
        }

        SearchControls searchControls = new SearchControls();
        searchControls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        searchControls.setReturningAttributes(null);

        NamingEnumeration<SearchResult> returnedResultList = null;
        String returnedUserEntry = "";
        boolean userEntryResolved = false;

        try {
            subDirContext = (DirContext) dirContext.lookup(escapeDNForSearch(userSearchBase));
            returnedResultList = dirContext.search(escapeDNForSearch(userSearchBase), userSearchFilter, searchControls);

            // Assume only one user is returned from the search.
            if (returnedResultList.hasMore()) {
                SearchResult userSearchResult = returnedResultList.next();
                returnedUserEntry = userSearchResult.getName();
                String updatedUserEntry = handleLdapUserIdAttributeChangesAndGetUserEntry(
                        processedClaimAttributes, subDirContext, returnedUserEntry);
                if (!StringUtils.equals(returnedUserEntry, updatedUserEntry)) {
                    removeRenamedUserFromUserCache(givenUserID, userSearchResult);
                    returnedUserEntry = updatedUserEntry;
                }
            }
            userEntryResolved = true;
        } catch (NamingException e) {
            String errorMessage = "Results could not be retrieved from the directory context for user : " + userID;

            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }

            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(returnedResultList);
            if (!userEntryResolved) {
                // The update stops here, so the contexts are not closed further down.
                JNDIUtil.closeContext(subDirContext);
                JNDIUtil.closeContext(dirContext);
            }
        }

        if (processedClaimAttributes.containsKey(realmConfig.getUserStoreProperty(
                LDAPConstants.USER_NAME_ATTRIBUTE))) {
            removeFromUserCache(userID);
        }

        Attributes updatedAttributes = new BasicAttributes(true);

        processedClaimAttributes.entrySet().forEach(claimEntry -> {
            Attribute currentUpdatedAttribute = new BasicAttribute(claimEntry.getKey());
            // Skipping profile configuration attribute.
            if (UserCoreConstants.PROFILE_CONFIGURATION.equals(claimEntry.getKey())) {
                return;
            }
            // If updated attribute value is null, remove its values.
            if (EMPTY_ATTRIBUTE_STRING.equals(claimEntry.getValue())) {
                currentUpdatedAttribute.clear();
            } else {
                String userAttributeSeparator = ",";

                if (claimEntry.getValue() != null && !claimEntry.getKey().equals("uid")
                        && !claimEntry.getKey().equals("sn")) {
                    String claimSeparator = realmConfig.getUserStoreProperty(MULTI_ATTRIBUTE_SEPARATOR);
                    if (claimSeparator != null && !claimSeparator.trim().isEmpty()) {
                        userAttributeSeparator = claimSeparator;
                    }
                    if (claimEntry.getValue().contains(userAttributeSeparator)) {
                        String[] claimValues = claimEntry.getValue().split(Pattern.quote(userAttributeSeparator));
                        for (String claimValue : claimValues) {
                            if (claimValue != null && claimValue.trim().length() > 0) {
                                currentUpdatedAttribute.add(claimValue);
                            }
                        }
                    } else {
                        currentUpdatedAttribute.add(claimEntry.getValue());
                    }
                } else {
                    currentUpdatedAttribute.add(claimEntry.getValue());
                }
            }
            updatedAttributes.put(currentUpdatedAttribute);
        });

        try {
            subDirContext.modifyAttributes(returnedUserEntry, DirContext.REPLACE_ATTRIBUTE,
                    updatedAttributes);
        } catch (NamingException e) {
            handleException(e, userID);
        } finally {
            JNDIUtil.closeContext(subDirContext);
            JNDIUtil.closeContext(dirContext);
        }
    }

    @Override
    protected void doSetUserAttributesWithID(String userID, Map<String, List<String>> claimAttributesToAdd,
                                             Map<String, List<String>> claimAttributesToDelete,
                                             Map<String, List<String>> claimAttributesToReplace, String profileName)
            throws NotImplementedException, UserStoreException {

        String givenUserID = userID;
        // Get the LDAP Directory context.
        DirContext dirContext = this.connectionSource.getContext();
        DirContext subDirContext = null;
        // Search the relevant user entry by user name.
        String userSearchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        String userSearchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_ID_SEARCH_FILTER);
        String userIDAttribute = realmConfig.getUserStoreProperty(USER_ID_ATTRIBUTE);

        if (log.isDebugEnabled()) {
            log.debug(String.format(
                    "Starting attribute update. userSearchBase: %s, userSearchFilter: %s, userIDAttribute: %s",
                    userSearchBase, userSearchFilter, userIDAttribute));
        }

        userSearchFilter = userSearchFilter.replaceAll(LDAPConstants.UID_EXACT_MATCH, userIDAttribute);

        if (OBJECT_GUID.equalsIgnoreCase(userIDAttribute) && isBinaryUserAttribute(userIDAttribute)) {
            userID = transformUUIDToObjectGUID(userID);
            userSearchFilter = userSearchFilter.replace("?", userID);
        } else {
            userSearchFilter = userSearchFilter.replace("?", escapeSpecialCharactersForFilter(userID));
        }

        SearchControls searchControls = new SearchControls();
        searchControls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        searchControls.setReturningAttributes(null);

        NamingEnumeration<SearchResult> returnedResultList = null;
        String returnedUserEntry = "";
        boolean userEntryResolved = false;

        try {
            subDirContext = (DirContext) dirContext.lookup(escapeDNForSearch(userSearchBase));
            returnedResultList = dirContext.search(escapeDNForSearch(userSearchBase), userSearchFilter, searchControls);

            // Assume only one user is returned from the search.
            if (returnedResultList.hasMore()) {
                SearchResult userSearchResult = returnedResultList.next();
                returnedUserEntry = userSearchResult.getName();
                String updatedUserEntry = handleLdapUserIdAttributeChangesAndGetUserEntry(
                        claimAttributesToReplace, subDirContext, returnedUserEntry);
                if (!StringUtils.equals(returnedUserEntry, updatedUserEntry)) {
                    removeRenamedUserFromUserCache(givenUserID, userSearchResult);
                    returnedUserEntry = updatedUserEntry;
                }
            }
            userEntryResolved = true;
        } catch (NamingException e) {
            String errorMessage = "Results could not be retrieved from the directory context for user : " + userID;

            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }

            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(returnedResultList);
            if (!userEntryResolved) {
                // The update stops here, so the contexts are not closed further down.
                JNDIUtil.closeContext(subDirContext);
                JNDIUtil.closeContext(dirContext);
            }
        }

        try {
            Attributes attributesToBeAdded = getUpdatedAttributes(userID, claimAttributesToAdd);
            Attributes attributesToBeDeleted = getUpdatedAttributes(userID, claimAttributesToDelete);
            Attributes attributesToBeReplaced = getUpdatedAttributes(userID, claimAttributesToReplace);

            try {
                subDirContext.modifyAttributes(returnedUserEntry, DirContext.ADD_ATTRIBUTE, attributesToBeAdded);
            } catch (Exception e) {
                if (!StringUtils.equals("error code 20 - ATTRIBUTE_OR_VALUE_EXISTS",
                        (e.getMessage()).split(":")[1].trim())) {
                    handleException(e, userID);
                }
            }
            try {
                subDirContext.modifyAttributes(returnedUserEntry, DirContext.REMOVE_ATTRIBUTE, attributesToBeDeleted);
            } catch (Exception e) {
                if (!StringUtils
                        .equals("error code 16 - NO_SUCH_ATTRIBUTE", (e.getMessage()).split(":")[1].trim())) {
                    handleException(e, userID);
                }
            }
            subDirContext.modifyAttributes(returnedUserEntry, DirContext.REPLACE_ATTRIBUTE, attributesToBeReplaced);
        } catch (NamingException e) {
            handleException(e, userID);
        } finally {
            JNDIUtil.closeContext(subDirContext);
            JNDIUtil.closeContext(dirContext);
        }
    }

    /**
     * Handle the modification of any changes to the userName attribute.
     *
     * @param userAttributeValues A map of user attributes and values.
     * @param subDirContext       Sub directory context.
     * @param returnedUserEntry   Returned result from the user search operation.
     * @throws NamingException Thrown if an error is occurred during the userName modification.
     */
    protected void handleLdapUserIdAttributeChanges(Map<String, ? extends Object> userAttributeValues,
                                                    DirContext subDirContext, String returnedUserEntry)
            throws NamingException {

        if (userAttributeValues.containsKey(LDAPConstants.UID)) {
            String attributeValue = StringUtils.EMPTY;
            if (userAttributeValues.get(LDAPConstants.UID) instanceof String) {
                Map<String, String> newMap = (Map<String, String>) userAttributeValues;
                attributeValue = (String) userAttributeValues.get(LDAPConstants.UID);
                newMap.put(LDAPConstants.UID, UserCoreUtil.removeDomainFromName(attributeValue));
            } else if (userAttributeValues.get(LDAPConstants.UID) instanceof List) {
                Map<String, List<String>> newMap = (Map<String, List<String>>) userAttributeValues;
                List<String> domainNameFreeUserName = new ArrayList<>();
                attributeValue = (String) ((List) userAttributeValues.get(LDAPConstants.UID)).get(0);
                domainNameFreeUserName.add(UserCoreUtil.removeDomainFromName(attributeValue));
                newMap.put(LDAPConstants.UID, domainNameFreeUserName);
            }
        }
    }

    /**
     * Handles user ID attribute changes and returns the user entry name to use for the rest of the update.
     */
    protected String handleLdapUserIdAttributeChangesAndGetUserEntry(Map<String, ? extends Object> userAttributeValues,
                                                                     DirContext subDirContext,
                                                                     String returnedUserEntry)
            throws NamingException {

        handleLdapUserIdAttributeChanges(userAttributeValues, subDirContext, returnedUserEntry);
        return returnedUserEntry;
    }

    /**
     * Clears the user DN cache and removes the user ID resolver cache entries of a user whose entry was renamed.
     */
    void removeRenamedUserFromUserCache(String userID, SearchResult userSearchResult) throws NamingException {

        // The renamed user can be cached under other user name spellings, also on other nodes only.
        clearUserCache();
        UserIdResolverCache userIdResolverCache = UserIdResolverCache.getInstance();
        userIdResolverCache.clearCacheEntry(userID, RESOLVE_USER_NAME_FROM_USER_ID_CACHE_NAME, tenantId);
        userIdResolverCache.clearCacheEntry(userID, RESOLVE_USER_NAME_FROM_UNIQUE_USER_ID_CACHE_NAME,
                MultitenantConstants.SUPER_TENANT_ID);
        Attributes attributes = userSearchResult.getAttributes();
        if (attributes == null) {
            return;
        }
        Attribute userNameAttribute =
                attributes.get(realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_ATTRIBUTE));
        if (userNameAttribute != null && userNameAttribute.get() instanceof String) {
            String userName = (String) userNameAttribute.get();
            removeFromUserCache(userName);
            String domainQualifiedUserName = UserCoreUtil.addDomainToName(userName, getMyDomainName());
            userIdResolverCache.clearCacheEntry(domainQualifiedUserName, RESOLVE_USER_ID_FROM_USER_NAME_CACHE_NAME,
                    tenantId);
            userIdResolverCache.clearCacheEntry(domainQualifiedUserName,
                    RESOLVE_USER_UNIQUE_ID_FROM_USER_NAME_CACHE_NAME, MultitenantConstants.SUPER_TENANT_ID);
        }
    }

    @Override
    public void doSetUserClaimValue(String userName, String claimURI, String claimValue, String profileName)
            throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    protected void doSetUserAttributeWithID(String userID, String attributeName, String value, String profileName)
            throws UserStoreException {
        // Get the LDAP Directory context.
        DirContext dirContext = this.connectionSource.getContext();
        DirContext subDirContext = null;
        // Search the relevant user entry by user name.
        String userSearchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        String userSearchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_ID_SEARCH_FILTER);
        String userIDAttribute = realmConfig.getUserStoreProperty(USER_ID_ATTRIBUTE);

        if (log.isDebugEnabled()) {
            log.debug(String.format(
                    "Starting attribute update. userSearchBase: %s, userSearchFilter: %s, userIDAttribute: %s",
                    userSearchBase, userSearchFilter, userIDAttribute));
        }

        userSearchFilter = userSearchFilter.replaceAll(LDAPConstants.UID_EXACT_MATCH, userIDAttribute);
        userSearchFilter = userSearchFilter.replace("?", escapeSpecialCharactersForFilter(userID));

        SearchControls searchControls = new SearchControls();
        searchControls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        searchControls.setReturningAttributes(null);

        NamingEnumeration<SearchResult> returnedResultList = null;
        String returnedUserEntry;

        try {
            returnedResultList = dirContext.search(escapeDNForSearch(userSearchBase), userSearchFilter, searchControls);
            // Assume only one user is returned from the search.
            returnedUserEntry = returnedResultList.next().getName();

        } catch (NamingException e) {
            String errorMessage = "Results could not be retrieved from the directory context for user : " + userID;

            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }

            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(returnedResultList);
        }

        try {
            Attributes updatedAttributes = new BasicAttributes(true);
            Attribute currentUpdatedAttribute = new BasicAttribute(attributeName);
            // If updated attribute value is null, remove its values.
            if (EMPTY_ATTRIBUTE_STRING.equals(value)) {
                currentUpdatedAttribute.clear();
            } else {
                if (attributeName.equals("uid") || attributeName.equals("sn")) {
                    currentUpdatedAttribute.add(value);
                } else {
                    String userAttributeSeparator = ",";
                    String claimSeparator = realmConfig.getUserStoreProperty(MULTI_ATTRIBUTE_SEPARATOR);

                    if (claimSeparator != null && !claimSeparator.trim().isEmpty()) {
                        userAttributeSeparator = claimSeparator;
                    }

                    if (value.contains(userAttributeSeparator)) {
                        StringTokenizer st = new StringTokenizer(value, userAttributeSeparator);

                        while (st.hasMoreElements()) {
                            String newVal = st.nextElement().toString();
                            if (newVal != null && newVal.trim().length() > 0) {
                                currentUpdatedAttribute.add(newVal.trim());
                            }
                        }
                    } else {
                        currentUpdatedAttribute.add(value);
                    }

                }
            }
            updatedAttributes.put(currentUpdatedAttribute);

            // Update the attributes in the relevant entry of the directory store.
            subDirContext = (DirContext) dirContext.lookup(escapeDNForSearch(userSearchBase));
            subDirContext.modifyAttributes(returnedUserEntry, DirContext.REPLACE_ATTRIBUTE, updatedAttributes);
        } catch (Exception e) {
            handleException(e, userID);
        } finally {
            JNDIUtil.closeContext(subDirContext);
            JNDIUtil.closeContext(dirContext);
        }
    }

    @Override
    public void doDeleteUserClaimValue(String userName, String claimURI, String profileName) throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doDeleteUserClaimValueWithID(String userID, String claimURI, String profileName)
            throws UserStoreException {

        String userName = doGetUserNameFromUserID(userID);
        // get the LDAP Directory context
        DirContext dirContext = this.connectionSource.getContext();
        DirContext subDirContext = null;
        // search the relevant user entry by user name
        String userSearchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        String userSearchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_SEARCH_FILTER);
        userSearchFilter = userSearchFilter.replace("?", escapeSpecialCharactersForFilter(userName));

        SearchControls searchControls = new SearchControls();
        searchControls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        searchControls.setReturningAttributes(null);

        NamingEnumeration<SearchResult> returnedResultList = null;
        String returnedUserEntry;

        try {
            returnedResultList = dirContext.search(escapeDNForSearch(userSearchBase), userSearchFilter, searchControls);
            // Assume only one user is returned from the search.
            returnedUserEntry = returnedResultList.next().getName();

        } catch (NamingException e) {
            String errorMessage = "Results could not be retrieved from the directory context for user : " + userName;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(returnedResultList);
        }

        try {
            Attributes updatedAttributes = new BasicAttributes(true);
            // if there is no attribute for profile configuration in LDAP, skip
            // updating it.
            // get the claimMapping related to this claimURI
            String attributeName;
            attributeName = getClaimAtrribute(claimURI, userName, null);

            Attribute currentUpdatedAttribute = new BasicAttribute(attributeName);

            updatedAttributes.put(currentUpdatedAttribute);

            subDirContext = (DirContext) dirContext.lookup(escapeDNForSearch(userSearchBase));
            subDirContext.modifyAttributes(returnedUserEntry, DirContext.REMOVE_ATTRIBUTE, updatedAttributes);

        } catch (Exception e) {
            handleException(e, userName);
        } finally {
            JNDIUtil.closeContext(subDirContext);
            JNDIUtil.closeContext(dirContext);
        }
    }

    @Override
    public void doDeleteUserClaimValues(String userName, String[] claims, String profileName)
            throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doDeleteUserClaimValuesWithID(String userID, String[] claims, String profileName)
            throws UserStoreException {

        String userName = doGetUserNameFromUserID(userID);
        // get the LDAP Directory context
        DirContext dirContext = this.connectionSource.getContext();
        DirContext subDirContext = null;
        // search the relevant user entry by user name
        String userSearchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        String userSearchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_SEARCH_FILTER);
        userSearchFilter = userSearchFilter.replace("?", escapeSpecialCharactersForFilter(userName));

        SearchControls searchControls = new SearchControls();
        searchControls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        searchControls.setReturningAttributes(null);

        NamingEnumeration<SearchResult> returnedResultList = null;
        String returnedUserEntry;

        try {

            returnedResultList = dirContext.search(escapeDNForSearch(userSearchBase), userSearchFilter, searchControls);
            // Assume only one user is returned from the search.
            returnedUserEntry = returnedResultList.next().getName();

        } catch (NamingException e) {
            String errorMessage = "Results could not be retrieved from the directory context for user : " + userName;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(returnedResultList);
        }

        try {
            Attributes updatedAttributes = new BasicAttributes(true);
            // if there is no attribute for profile configuration in LDAP, skip
            // updating it.
            // get the claimMapping related to this claimURI

            for (String claimURI : claims) {
                String attributeName = getClaimAtrribute(claimURI, userName, null);
                Attribute currentUpdatedAttribute = new BasicAttribute(attributeName);
                updatedAttributes.put(currentUpdatedAttribute);
            }

            subDirContext = (DirContext) dirContext.lookup(escapeDNForSearch(userSearchBase));
            subDirContext.modifyAttributes(returnedUserEntry, DirContext.REMOVE_ATTRIBUTE, updatedAttributes);

        } catch (Exception e) {
            handleException(e, userName);
        } finally {
            JNDIUtil.closeContext(subDirContext);
            JNDIUtil.closeContext(dirContext);
        }
    }

    @Override
    public void doAddRole(String roleName, String[] userList, boolean shared) throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doAddRoleWithID(String roleName, String[] userIDList, boolean shared) throws UserStoreException {

        List<String> userList = getUserNamesFromUserIDs(Arrays.asList(userIDList));
        String userStoreDomain = getMyDomainName();
        boolean containsInvalidUsernames = userList.stream()
                .anyMatch(username -> !UserCoreUtil.extractDomainFromName(username).equalsIgnoreCase(userStoreDomain));

        if (containsInvalidUsernames) {
            throw new UserStoreException("One or more users in the users list: " + userList + " do not belong to the" +
                    " user store: " + userStoreDomain);
        }

        userList = userList.stream().map(UserCoreUtil::removeDomainFromName).collect(Collectors.toList());
        RoleContext roleContext;
        roleContext = createRoleContext(roleName);
        roleContext.setMembers(userList.toArray(new String[0]));
        addLDAPRole(roleContext);
        if (shared && isSharedGroupEnabled()) {
            String tenantDomain = CarbonContext.getThreadLocalCarbonContext().getTenantDomain();
            roleName = roleName + UserCoreConstants.TENANT_DOMAIN_COMBINER + tenantDomain;
            roleContext = createRoleContext(roleName);
            addLDAPRole(roleContext);
        }
    }

    @Override
    public void doUpdateGroupNameByGroupId(String groupId, String newGroupName) throws UserStoreException {

        if (!isUniqueGroupIdEnabled()) {
            throw new UserStoreException("Group ID is not supported for userstore: " + getMyDomainName());
        }
        if (StringUtils.isBlank(groupId)) {
            throw new UserStoreException(ERROR_EMPTY_GROUP_ID.getMessage());
        }
        if (StringUtils.isBlank(newGroupName)) {
            throw new UserStoreException(ERROR_EMPTY_GROUP_NAME.getMessage());
        }
        String oldGroupName = doGetGroupNameFromGroupId(groupId);
        if (StringUtils.isBlank(oldGroupName)) {
            throw new UserStoreException(
                    String.format(ERROR_NO_GROUP_FOUND_WITH_ID.getMessage(), groupId, tenantDomain));
        }
        doUpdateRoleName(UserCoreUtil.removeDomainFromName(oldGroupName), UserCoreUtil.removeDomainFromName(
                newGroupName));
    }

    @Override
    public void doUpdateUserListOfGroup(String groupId, List<String> deletedUserIds, List<String> newUserIds)
            throws UserStoreException {

        if (!isUniqueGroupIdEnabled()) {
            throw new UserStoreException("Group ID is not supported for userstore: " + getMyDomainName());
        }
        if (StringUtils.isBlank(groupId)) {
            throw new UserStoreException(ERROR_EMPTY_GROUP_ID.getMessage());
        }
        String groupName = doGetGroupNameFromGroupId(groupId);
        if (StringUtils.isBlank(groupId)) {
            throw new UserStoreException(
                    String.format(ERROR_NO_GROUP_FOUND_WITH_ID.getMessage(), groupId, tenantDomain));
        }
        doUpdateUserListOfRoleWithID(UserCoreUtil.removeDomainFromName(groupName),
                deletedUserIds.toArray(new String[0]), newUserIds.toArray(new String[0]));
    }

    private List<String> getDomainFreeUsersFromUserIds(String domain, List<String> userIds) throws UserStoreException {

        List<String> userList = getUserNamesFromUserIDs(userIds);
        // Check whether the users belong to the same user store.
        boolean containsInvalidUsers = userList.stream()
                .anyMatch(username -> !UserCoreUtil.extractDomainFromName(username).equalsIgnoreCase(domain));
        if (containsInvalidUsers) {
            throw new UserStoreException(String.format("One or more users in the users list: %s do not " +
                    "belong to the user store: %s", userList, domain));
        }
        return userList.stream().map(UserCoreUtil::removeDomainFromName).collect(Collectors.toList());
    }

    @Override
    public void doDeleteGroupByGroupId(String groupId) throws UserStoreException {

        if (!isUniqueGroupIdEnabled()) {
            throw new UserStoreException("Group ID is not supported for userstore: " + getMyDomainName());
        }
        if (StringUtils.isBlank(groupId)) {
            throw new UserStoreException(ERROR_EMPTY_GROUP_ID.getMessage());
        }
        String groupName = doGetGroupNameFromGroupId(groupId);
        if (StringUtils.isBlank(groupId)) {
            throw new UserStoreException(
                    String.format(ERROR_NO_GROUP_FOUND_WITH_ID.getMessage(), groupId, tenantDomain));
        }
        doDeleteRole(UserCoreUtil.removeDomainFromName(groupName));
    }

    @Override
    public Group doAddGroup(String groupName, String groupId, List<String> userIds, Map<String, String> claims)
            throws UserStoreException {

        if (CollectionUtils.isEmpty(userIds) && !emptyRolesAllowed) {
            throw new UserStoreClientException(
                    "Can not create an empty group. There should be at least one user for the group");
        }
        List<String> userList = getUserNamesFromUserIDs(userIds);
        String userStoreDomain = getMyDomainName();
        // Check whether the users belong to the same user store.
        boolean containsInvalidUsers = userList.stream()
                .anyMatch(username -> !UserCoreUtil.extractDomainFromName(username).equalsIgnoreCase(userStoreDomain));

        if (containsInvalidUsers) {
            throw new UserStoreException(String.format("One or more users in the users list: %s do not " +
                    "belong to the user store: %s", userList, userStoreDomain));
        }
        userList = userList.stream().map(UserCoreUtil::removeDomainFromName).collect(Collectors.toList());
        if (!isUniqueGroupIdEnabled()) {
            throw new UserStoreException("Group ID is not supported for userstore: " + userStoreDomain);
        }
        persistGroup(groupName, groupId, userStoreDomain, userList.toArray(new String[0]), claims);
        return doGetGroupFromGroupName(groupName, null);
    }

    protected void persistGroup(String groupName, String groupId, String domainName, String[] userList,
                                Map<String, String> claimList) throws UserStoreException {

        RoleContext roleContext = createRoleContext(groupName);
        String groupEntryObjectClass = ((LDAPRoleContext) roleContext).getGroupEntryObjectClass();
        String groupNameAttribute = ((LDAPRoleContext) roleContext).getRoleNameProperty();
        String searchBase = ((LDAPRoleContext) roleContext).getSearchBase();

        DirContext mainDirContext = this.connectionSource.getContext();
        DirContext groupContext = null;
        NamingEnumeration<SearchResult> results = null;

        // Create the attribute set for group entry.
        Attributes groupAttributes = new BasicAttributes(true);

        // Create group entry's object class attribute.
        Attribute objectClassAttribute = new BasicAttribute(LDAPConstants.OBJECT_CLASS_NAME);
        objectClassAttribute.add(groupEntryObjectClass);
        groupAttributes.put(objectClassAttribute);

        // Create cn attribute.
        Attribute cnAttribute = new BasicAttribute(groupNameAttribute);
        cnAttribute.add(groupName);
        groupAttributes.put(cnAttribute);
        // Set group attributes.
        setGroupAttributes(groupName, groupId, groupNameAttribute, domainName, claimList, groupAttributes);

        try {
            if (ArrayUtils.isNotEmpty(userList)) {
                String memberAttributeName = realmConfig.getUserStoreProperty(LDAPConstants.MEMBERSHIP_ATTRIBUTE);
                Attribute memberAttribute = new BasicAttribute(memberAttributeName);
                for (String userName : userList) {
                    if (StringUtils.isBlank(userName)) {
                        continue;
                    }
                    // Search the user in user search base.
                    String searchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_SEARCH_FILTER);
                    searchFilter = searchFilter.replace("?", escapeSpecialCharactersForFilter(userName));
                    results = searchInUserBase(searchFilter, new String[]{}, SearchControls.SUBTREE_SCOPE,
                            mainDirContext);
                    // We assume only one user with the given username under user search base.
                    SearchResult userResult;
                    if (results.hasMore()) {
                        userResult = results.next();
                    } else {
                        throw new UserStoreException(
                                "There is no user with the user name: " + userName + " to be added to this role");
                    }
                    // Get the DN.
                    String userEntryDN = userResult.getNameInNamespace();
                    // Put it as member-attribute value.
                    memberAttribute.add(userEntryDN);
                }
                groupAttributes.put(memberAttribute);
            }
            groupContext = (DirContext) mainDirContext.lookup(escapeDNForSearch(searchBase));
            NameParser ldapParser = groupContext.getNameParser("");
            /*
             * Name compoundGroupName = ldapParser.parse(groupNameAttributeName + "=" +
             * roleName);
             */
            Name compoundGroupName = ldapParser.parse("cn=" + groupName);
            groupContext.bind(compoundGroupName, null, groupAttributes);
        } catch (NamingException e) {
            throw new UserStoreException(
                    String.format("Error adding group: %s to userstore: %s", groupName, domainName), e);
        } finally {
            JNDIUtil.closeNamingEnumeration(results);
            JNDIUtil.closeContext(groupContext);
            JNDIUtil.closeContext(mainDirContext);
        }
    }

    protected void addLDAPRole(RoleContext context) throws UserStoreException {

        String roleName = context.getRoleName();
        String[] userList = context.getMembers();
        String groupEntryObjectClass = ((LDAPRoleContext) context).getGroupEntryObjectClass();
        String groupNameAttribute = ((LDAPRoleContext) context).getRoleNameProperty();
        String searchBase = ((LDAPRoleContext) context).getSearchBase();

        if ((ArrayUtils.isEmpty(userList)) && !emptyRolesAllowed) {
            String errorMessage = "Can not create empty role. There should be at least " + "one user for the role.";
            throw new UserStoreException(errorMessage);
        } else if (userList == null && emptyRolesAllowed
                || userList != null && userList.length > 0 && !emptyRolesAllowed || emptyRolesAllowed) {

            // if (userList.length > 0) {
            DirContext mainDirContext = this.connectionSource.getContext();
            DirContext groupContext = null;
            NamingEnumeration<SearchResult> results = null;

            try {
                // create the attribute set for group entry
                Attributes groupAttributes = new BasicAttributes(true);

                // create group entry's object class attribute
                Attribute objectClassAttribute = new BasicAttribute(LDAPConstants.OBJECT_CLASS_NAME);
                objectClassAttribute.add(groupEntryObjectClass);
                groupAttributes.put(objectClassAttribute);

                // create cn attribute
                Attribute cnAttribute = new BasicAttribute(groupNameAttribute);
                cnAttribute.add(roleName);
                groupAttributes.put(cnAttribute);
                // following check is for if emptyRolesAllowed made this
                // code executed.
                if (userList != null && userList.length > 0) {

                    String memberAttributeName = realmConfig.getUserStoreProperty(LDAPConstants.MEMBERSHIP_ATTRIBUTE);
                    Attribute memberAttribute = new BasicAttribute(memberAttributeName);
                    for (String userName : userList) {

                        if (userName == null || userName.trim().length() == 0) {
                            continue;
                        }
                        // search the user in user search base
                        String searchFilter = realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_SEARCH_FILTER);
                        searchFilter = searchFilter.replace("?", escapeSpecialCharactersForFilter(userName));
                        results = searchInUserBase(searchFilter, new String[] {}, SearchControls.SUBTREE_SCOPE,
                                mainDirContext);
                        // we assume only one user with the given user
                        // name under user search base.
                        SearchResult userResult = null;
                        if (results.hasMore()) {
                            userResult = results.next();
                        } else {
                            String errorMsg =
                                    "There is no user with the user name: " + userName + " to be added to this role.";
                            logger.error(errorMsg);
                            throw new UserStoreException(errorMsg);
                        }
                        // get his DN
                        String userEntryDN = userResult.getNameInNamespace();
                        // put it as member-attribute value
                        memberAttribute.add(userEntryDN);
                    }
                    groupAttributes.put(memberAttribute);
                }

                groupContext = (DirContext) mainDirContext.lookup(escapeDNForSearch(searchBase));
                NameParser ldapParser = groupContext.getNameParser("");
                /*
                 * Name compoundGroupName = ldapParser.parse(groupNameAttributeName + "=" +
                 * roleName);
                 */
                Name compoundGroupName = ldapParser.parse("cn=" + roleName);
                groupContext.bind(compoundGroupName, null, groupAttributes);

            } catch (NamingException e) {
                String errorMsg = "Role: " + roleName + " could not be added.";
                if (log.isDebugEnabled()) {
                    log.debug(errorMsg, e);
                }
                throw new UserStoreException(errorMsg, e);
            } catch (Exception e) {
                String errorMsg = "Role: " + roleName + " could not be added.";
                if (log.isDebugEnabled()) {
                    log.debug(errorMsg, e);
                }
                throw new UserStoreException(errorMsg, e);
            } finally {
                JNDIUtil.closeNamingEnumeration(results);
                JNDIUtil.closeContext(groupContext);
                JNDIUtil.closeContext(mainDirContext);
            }

        }
    }

    private void setGroupAttributes(String groupName, String groupId, String groupNameAttribute, String domain,
                                    Map<String, String> claims, Attributes basicAttributes) throws UserStoreException {

        String immutableAttributesProperty = Optional.ofNullable(realmConfig
                .getUserStoreProperty(UserStoreConfigConstants.immutableAttributes)).orElse(StringUtils.EMPTY);
        String groupIDAttribute = realmConfig.getUserStoreProperty(GROUP_ID_ATTRIBUTE);
        String[] immutableAttributes = StringUtils.split(immutableAttributesProperty, ",");

        // If the group id is immutable, we should not generate a new uuid.
        if (ArrayUtils.contains(immutableAttributes, groupIDAttribute)) {
            log.debug(String.format("Group id for userstore: %s is immutable. Skipping already generated group " +
                    "id: %s for group: %s", domain, groupId, groupName));
        } else {
            BasicAttribute claim = new BasicAttribute(groupIDAttribute);
            claim.add(groupId);
            basicAttributes.put(claim);
        }
        if (MapUtils.isEmpty(claims)) {
            return;
        }
        for (Map.Entry<String, String> entry : claims.entrySet()) {
            if (EMPTY_ATTRIBUTE_STRING.equals(entry.getValue())) {
                continue;
            }
            String claimValue = entry.getValue();
            String attributeName;
            try {
                attributeName = getClaimAtrribute(entry.getKey(), groupName, null);
                if (StringUtils.isBlank(attributeName)) {
                    continue;
                }
            } catch (org.wso2.carbon.user.api.UserStoreException e) {
                throw new UserStoreException("Error in obtaining claim mapping for userstore: " + domain, e);
            }
            if (groupNameAttribute.equals(attributeName) || groupIDAttribute.equals(attributeName)) {
                // CN is added separately.
                continue;
            }
            // Skip in case of immutable attribute passing via the claim map.
            if (ArrayUtils.contains(immutableAttributes, attributeName)) {
                if (log.isDebugEnabled()) {
                    log.debug("Skipped Immutable attribute: " + attributeName);
                }
                continue;
            }
            // We only get mutable attributes here.
            BasicAttribute claim = new BasicAttribute(attributeName);
            claim.add(claimValue);
            basicAttributes.put(claim);
        }
    }

    @Override
    public void doUpdateRoleListOfUser(String userName, String[] deletedRoles, String[] newRoles)
            throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doUpdateRoleListOfUserWithID(String userID, String[] deletedRoles, String[] newRoles)
            throws UserStoreException {

        String userName = doGetUserNameFromUserID(userID);
        // get the DN of the user entry
        String userNameDN = this.getNameInSpaceForUserName(userName);
        String membershipAttribute = realmConfig.getUserStoreProperty(LDAPConstants.MEMBERSHIP_ATTRIBUTE);
        String roleNameAttribute = realmConfig.getUserStoreProperty(LDAPConstants.GROUP_NAME_ATTRIBUTE);

        /*
         * check deleted roles and delete member entries from relevant groups.
         */
        String errorMessage;
        String roleSearchFilter;
        DirContext mainDirContext = this.connectionSource.getContext();

        try {
            if (deletedRoles != null && deletedRoles.length != 0) {
                // perform validation for empty role occurrences before
                // updating in LDAP
                // check whether this is shared roles and where shared roles are
                // enable

                for (String deletedRole : deletedRoles) {
                    LDAPRoleContext context = (LDAPRoleContext) createRoleContext(deletedRole);
                    deletedRole = context.getRoleName();
                    String searchFilter = context.getSearchFilter();
                    roleSearchFilter = searchFilter.replace("?", escapeSpecialCharactersForFilter(deletedRole));
                    String[] returningAttributes = new String[] { membershipAttribute };
                    String searchBase = context.getSearchBase();
                    NamingEnumeration<SearchResult> groupResults = searchInGroupBase(roleSearchFilter,
                            returningAttributes, SearchControls.SUBTREE_SCOPE, mainDirContext, searchBase);
                    SearchResult resultedGroup = null;
                    if (groupResults.hasMore()) {
                        resultedGroup = groupResults.next();
                    }
                    if (resultedGroup != null && isOnlyUserInRole(userNameDN, resultedGroup) && !emptyRolesAllowed) {
                        errorMessage = userName + " is the only user in the role: " + deletedRole
                                + ". Hence can not delete user from role.";
                        throw new UserStoreException(errorMessage);
                    }

                    JNDIUtil.closeNamingEnumeration(groupResults);
                }
                // if empty role violation does not happen, continue
                // updating the LDAP.
                for (String deletedRole : deletedRoles) {

                    if (StringUtils.isNotEmpty(deletedRole)) {
                        LDAPRoleContext context = (LDAPRoleContext) createRoleContext(deletedRole);
                        deletedRole = context.getRoleName();
                        String searchFilter = context.getSearchFilter();

                        if (isExistingRole(deletedRole)) {
                            roleSearchFilter = "(&" + searchFilter.replace("?",
                                    escapeSpecialCharactersForFilter(deletedRole)) + "(" + membershipAttribute + "=" +
                                    escapeSpecialCharactersForFilter(userNameDN) + "))";
                            if (log.isDebugEnabled()) {
                                log.debug("Searching in the group where the user is assigned with search filter: " +
                                        roleSearchFilter);
                            }
                            String[] returningAttributes = new String[] { membershipAttribute, roleNameAttribute };
                            String searchBase = context.getSearchBase();
                            NamingEnumeration<SearchResult> groupResults = searchInGroupBase(roleSearchFilter,
                                    returningAttributes, SearchControls.SUBTREE_SCOPE, mainDirContext, searchBase);
                            SearchResult resultedGroup = null;
                            String groupDN = null;
                            if (groupResults.hasMore()) {
                                resultedGroup = groupResults.next();
                                groupDN = getGroupName(resultedGroup, searchBase);
                            }
                            if (resultedGroup != null) {
                                this.modifyUserInRole(userNameDN, groupDN, DirContext.REMOVE_ATTRIBUTE, searchBase);
                            } else {
                                errorMessage =
                                        "User: " + URLEncoder.encode(userName, String.valueOf(StandardCharsets.UTF_8))
                                                + " does not belongs to role: " + URLEncoder
                                                .encode(deletedRole, String.valueOf(StandardCharsets.UTF_8));
                                throw new UserStoreException(errorMessage);
                            }

                            JNDIUtil.closeNamingEnumeration(groupResults);

                            // need to update authz cache of user since roles
                            // are deleted
                            String userNameWithDomain = UserCoreUtil.addDomainToName(userName, getMyDomainName());
                            userRealm.getAuthorizationManager().clearUserAuthorization(userNameWithDomain);

                        } else {
                            errorMessage = "The role: " + URLEncoder
                                    .encode(deletedRole, String.valueOf(StandardCharsets.UTF_8)) + " does not exist.";
                            throw new UserStoreException(errorMessage);
                        }
                    }
                }
            }
            if (newRoles != null && newRoles.length != 0) {

                for (String newRole : newRoles) {

                    if (StringUtils.isNotEmpty(newRole)) {
                        LDAPRoleContext context = (LDAPRoleContext) createRoleContext(newRole);
                        newRole = context.getRoleName();
                        String searchFilter = context.getSearchFilter();

                        if (isExistingRole(newRole)) {
                            roleSearchFilter = "(&" + searchFilter.replace("?",
                                    escapeSpecialCharactersForFilter(newRole)) + "(" + membershipAttribute + "=" +
                                    escapeSpecialCharactersForFilter(userNameDN) + "))";
                            if (log.isDebugEnabled()) {
                                log.debug("Searching in the group where the user is assigned with search filter: " +
                                        roleSearchFilter);
                            }
                            String[] returningAttributes = new String[] { membershipAttribute, roleNameAttribute };
                            String searchBase = context.getSearchBase();

                            NamingEnumeration<SearchResult> groupResults = searchInGroupBase(roleSearchFilter,
                                    returningAttributes, SearchControls.SUBTREE_SCOPE, mainDirContext, searchBase);
                            // assume only one group with given group name
                            //TODO - https://github.com/wso2/product-is/issues/11925
                            if (!groupResults.hasMore()) {
                                modifyUserInRoleWithRecursiveSearch(userNameDN, newRole, DirContext.ADD_ATTRIBUTE,
                                        searchBase);
                            } else {
                                errorMessage = "User: " + userName + " already belongs to role: " + newRole;
                                throw new UserStoreException(errorMessage);
                            }

                            JNDIUtil.closeNamingEnumeration(groupResults);

                        } else {
                            errorMessage =
                                    "The role: " + URLEncoder.encode(newRole, String.valueOf(StandardCharsets.UTF_8))
                                            + " does not exist.";
                            throw new UserStoreException(errorMessage);
                        }
                    }
                }
            }

        } catch (NamingException e) {
            errorMessage = "Error occurred while modifying the role list of user: " + userName;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } catch (UnsupportedEncodingException e) {
            errorMessage = "Error occurred while encoding the role value.";
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeContext(mainDirContext);
        }
    }

    /**
     * Resolves groupDN which is used in doUpdateRoleListOfUser method to modify the roles of the user.
     *
     * @param searchFilter Search filter.
     * @param role         Role to be assigned to a user.
     * @param context      LDAPRoleContext.
     * @return String groupDN.
     * @throws UserStoreException Error in resolving groupDN.
     */
    private String resolveGroupDN(String searchFilter, String role, LDAPRoleContext context) throws UserStoreException {

        String roleSearchFilter = searchFilter.replace("?", escapeSpecialCharactersForFilter(role));
        String[] returningAttributes = new String[]{};
        String searchBase = context.getSearchBase();
        DirContext mainDirContext = this.connectionSource.getContext();

        try {
            NamingEnumeration<SearchResult> groupResults = searchInGroupBase(roleSearchFilter, returningAttributes,
                    SearchControls.SUBTREE_SCOPE, mainDirContext, searchBase);
            SearchResult resultedGroup;
            String groupDN = null;
            if (groupResults.hasMore()) {
                resultedGroup = groupResults.next();
                groupDN = resultedGroup.getName();
            }
            return groupDN;
        } catch (NamingException e) {
            String errorMessage = "Error while resolving the GroupDN.";
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeContext(mainDirContext);
        }
    }

    private String getGroupName(SearchResult resultedGroup, String searchBase) throws NamingException {

        Attribute attribute = resultedGroup.getAttributes()
                .get(realmConfig.getUserStoreProperty(LDAPConstants.GROUP_NAME_ATTRIBUTE));
        if (attribute == null) {
            return resultedGroup.getName();
        } else {
            // Handling role in sub group directory.
            String groupDN = StringUtils.replace(resultedGroup.getName(), searchBase, EMPTY_ATTRIBUTE_STRING);
            if (StringUtils.isNotBlank(groupDN) && StringUtils.endsWith(groupDN, ",")) {
                groupDN = StringUtils.substring(groupDN,0, -1);
            }
            // Handling role in main Group search base.
            if (StringUtils.split(groupDN, EQUAL_SIGN).length == 2) {
                String groupNameAttributeValue = (String) attribute.get();
                return realmConfig.getUserStoreProperty(LDAPConstants.GROUP_NAME_ATTRIBUTE)
                        + EQUAL_SIGN + groupNameAttributeValue;
            }
            return groupDN;
        }
    }

    @Override
    public void doUpdateUserListOfRole(String roleName, String[] deletedUsers, String[] newUsers)
            throws UserStoreException {

        throw new UserStoreException("Operation is not supported.");
    }

    @Override
    public void doUpdateUserListOfRoleWithID(String roleName, String[] deletedUserIDs, String[] newUserIDs)
            throws UserStoreException {

        List<String> deletedUsers = getUserNamesFromUserIDs(Arrays.asList(deletedUserIDs)).stream()
                .map(UserCoreUtil::removeDomainFromName)
                .collect(Collectors.toList());;
        List<String> newUsers = getUserNamesFromUserIDs(Arrays.asList(newUserIDs)).stream()
                .map(UserCoreUtil::removeDomainFromName)
                .collect(Collectors.toList());
        String errorMessage;
        NamingEnumeration<SearchResult> groupSearchResults = null;

        LDAPRoleContext ctx = (LDAPRoleContext) createRoleContext(roleName);
        roleName = ctx.getRoleName();

        String searchFilter = ctx.getSearchFilter();

        if (isExistingLDAPRole(ctx)) {

            DirContext mainDirContext = this.connectionSource.getContext();

            try {
                searchFilter = searchFilter.replace("?", escapeSpecialCharactersForFilter(roleName));
                String roleNameAttribute = realmConfig.getUserStoreProperty(LDAPConstants.GROUP_NAME_ATTRIBUTE);
                String[] returningAttributes = new String[]{roleNameAttribute};

                String searchBase = ctx.getSearchBase();
                groupSearchResults = searchInGroupBase(searchFilter, returningAttributes, SearchControls.SUBTREE_SCOPE,
                        mainDirContext, searchBase);
                SearchResult resultedGroup = null;
                String groupName = null;
                while (groupSearchResults.hasMoreElements()) {
                    resultedGroup = groupSearchResults.next();
                    groupName = getGroupName(resultedGroup, searchBase);
                }
                // check whether update operations are going to violate non
                // empty role
                // restriction specified in user-mgt.xml by
                // checking whether all users are trying to be deleted
                // before updating LDAP.
                if (!emptyRolesAllowed) {
                    errorMessage = "There should be at least one member in the role. "
                            + "Hence can not delete all the members.";
                    throw new UserStoreException(errorMessage);

                } else {
                    List<String> newUserList = new ArrayList<>();
                    List<String> deleteUserList = new ArrayList<>();
                    Map<String, String> userDnToUserNameMapping = new HashMap<>();

                    if (!newUsers.isEmpty()) {
                        String invalidUserList = "";
                        String existingUserList = "";

                        for (String newUser : newUsers) {
                            if (StringUtils.isEmpty(newUser)) {
                                continue;
                            }
                            String userNameDN = getNameInSpaceForUserName(newUser);
                            if (userNameDN == null) {
                                invalidUserList += newUser + " ";
                            } else if (isUserInRole(userNameDN, resultedGroup)) {
                                existingUserList += userNameDN + ",";
                            } else {
                                newUserList.add(userNameDN);
                            }
                        }
                        if (!StringUtils.isEmpty(invalidUserList) || !StringUtils.isEmpty(existingUserList)) {
                            errorMessage = (StringUtils.isEmpty(invalidUserList) ?
                                    "" :
                                    "'" + invalidUserList + "' not in the user store. ") + (StringUtils
                                    .isEmpty(existingUserList) ?
                                    "" :
                                    "'" + existingUserList + "' already belong to the role : " + roleName);
                            throw new UserStoreException(errorMessage);
                        }
                    }

                    if (!deletedUsers.isEmpty()) {
                        StringBuilder invalidUserList = new StringBuilder();
                        for (String deletedUser : deletedUsers) {
                            if (StringUtils.isEmpty(deletedUser)) {
                                continue;
                            }
                            String userNameDN = getNameInSpaceForUserName(deletedUser);
                            if (userNameDN == null) {
                                invalidUserList.append(deletedUser).append(",");
                            } else {
                                deleteUserList.add(userNameDN);
                                userDnToUserNameMapping.put(userNameDN, deletedUser);
                            }
                        }
                        if (!StringUtils.isEmpty(invalidUserList.toString())) {
                            errorMessage = "'" + invalidUserList + "' not in the user store.";
                            throw new UserStoreException(errorMessage);
                        }

                    }

                    for (String userNameDN : newUserList) {
                        modifyUserInRole(userNameDN, groupName, DirContext.ADD_ATTRIBUTE, searchBase);
                    }

                    for (String userNameDN : deleteUserList) {
                        modifyUserInRole(userNameDN, groupName, DirContext.REMOVE_ATTRIBUTE, searchBase);
                        // needs to clear authz cache for deleted users
                        String deletedUserName = userDnToUserNameMapping.get(userNameDN);
                        String deletedUserNameWithDomain = UserCoreUtil
                                .addDomainToName(deletedUserName, getMyDomainName());
                        userRealm.getAuthorizationManager().clearUserAuthorization(deletedUserNameWithDomain);
                    }
                }
            } catch (NamingException e) {
                errorMessage = "Error occurred while modifying the user list of role: " + roleName;
                if (log.isDebugEnabled()) {
                    log.debug(errorMessage, e);
                }
                throw new UserStoreException(errorMessage, e);
            } finally {
                JNDIUtil.closeNamingEnumeration(groupSearchResults);
                JNDIUtil.closeContext(mainDirContext);
            }
        } else {
            errorMessage = "The role: " + roleName + " does not exist.";
            if (log.isDebugEnabled()) {
                log.debug(errorMessage);
            }
            throw new UserStoreException(errorMessage);
        }
    }

    /**
     * Either delete or add user from/to group.
     *
     * @param userNameDN : distinguish name of user entry.
     * @param groupRDN   : relative distinguish name of group entry
     * @param modifyType : modify attribute type in DirCOntext.
     * @throws UserStoreException
     */
    protected void modifyUserInRole(String userNameDN, String groupRDN, int modifyType, String searchBase)
            throws UserStoreException {

        if (log.isDebugEnabled()) {
            logger.debug("Modifying role: " + groupRDN + " with type: " + modifyType + " user: " + userNameDN
                    + " in search base: " + searchBase);
        }

        DirContext mainDirContext = null;
        DirContext groupContext = null;
        try {
            mainDirContext = this.connectionSource.getContext();
            groupContext = (DirContext) mainDirContext.lookup(escapeDNForSearch(searchBase));
            String memberAttributeName = realmConfig.getUserStoreProperty(LDAPConstants.MEMBERSHIP_ATTRIBUTE);
            Attributes modifyingAttributes = new BasicAttributes(true);
            Attribute memberAttribute = new BasicAttribute(memberAttributeName);
            memberAttribute.add(userNameDN);
            modifyingAttributes.put(memberAttribute);

            groupContext.modifyAttributes(groupRDN, modifyType, modifyingAttributes);
            if (log.isDebugEnabled()) {
                logger.debug("User: " + userNameDN + " was successfully " + "modified in LDAP group: " + groupRDN);
            }
        } catch (NameAlreadyBoundException e) {
            // If concurrent requests bypass the existing user validation check, it can throw an exception
            // regarding unique key violation. Since the user addition is successful, the exception is ignored.
            if (log.isDebugEnabled()) {
                log.debug(String.format("Similar entry found when adding the user to LDAP role: %s. " +
                        "Hence skipping the user addition", groupRDN), e);
            }
            throw new UserStoreException("Duplicate error occurred while modifying user entry: " + userNameDN +
                    " in LDAP role: " + groupRDN,
                    UserCoreErrorConstants.ErrorMessages.ERROR_CODE_DUPLICATE_WHILE_UPDATING_USER_OF_ROLE.getCode());
        } catch (NamingException e) {
            String errorMessage =
                    "Error occurred while modifying user entry: " + userNameDN + " in LDAP role: " + groupRDN;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage,
                    UserCoreErrorConstants.ErrorMessages.ERROR_CODE_NON_EXISTING_USER.getCode());
        } finally {
            JNDIUtil.closeContext(groupContext);
            JNDIUtil.closeContext(mainDirContext);
        }
    }

    /**
     * Either delete or add user from/to group while recursively checking in the sub-directory paths.
     *
     * @param userNameDN : distinguish name of user entry.
     * @param groupRDN   : relative distinguish name of group entry
     * @param modifyType : modify attribute type in DirCOntext.
     * @throws UserStoreException
     */
    protected void modifyUserInRoleWithRecursiveSearch(String userNameDN, String groupRDN, int modifyType,
                                                       String searchBase) throws UserStoreException {

        if (log.isDebugEnabled()) {
            logger.debug("Modifying role: " + groupRDN + " with type: " + modifyType + " user: " + userNameDN
                    + " in search base: " + searchBase);
        }
        DirContext dirContext = this.connectionSource.getContext();
        SearchControls searchControls = new SearchControls();
        searchControls.setSearchScope(SearchControls.SUBTREE_SCOPE);
        searchControls.setReturningAttributes(null);
        String groupSearchFilter = realmConfig
                .getUserStoreProperty(LDAPConstants.ROLE_NAME_FILTER);
        groupSearchFilter = groupSearchFilter.replace("?", escapeSpecialCharactersForFilter(groupRDN));
        NamingEnumeration<SearchResult> returnedResultList = null;
        String returnedGroupEntry;
        try {
            returnedResultList = dirContext.search(escapeDNForSearch(groupSearchBase),
                    groupSearchFilter, searchControls);
            // Assume only one group is returned from the search.
            returnedGroupEntry = returnedResultList.next().getName();
        } catch (NamingException e) {
            String errorMessage = "Results could not be retrieved from the directory context for group : " + groupRDN;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(returnedResultList);
        }
        DirContext mainDirContext = null;
        DirContext groupContext = null;
        try {
            mainDirContext = this.connectionSource.getContext();
            groupContext = (DirContext) mainDirContext.lookup(escapeDNForSearch(searchBase));
            String memberAttributeName = realmConfig.getUserStoreProperty(LDAPConstants.MEMBERSHIP_ATTRIBUTE);
            Attributes modifyingAttributes = new BasicAttributes(true);
            Attribute memberAttribute = new BasicAttribute(memberAttributeName);
            memberAttribute.add(userNameDN);
            modifyingAttributes.put(memberAttribute);
            groupContext.modifyAttributes(returnedGroupEntry, modifyType, modifyingAttributes);
            if (log.isDebugEnabled()) {
                logger.debug("User: " + userNameDN + " was successfully " + "modified in LDAP group: "
                        + groupRDN);
            }
        } catch (NamingException e) {
            String errorMessage = "Error occurred while modifying user entry: " + userNameDN
                    + " in LDAP role: " + groupRDN;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage);
        } finally {
            JNDIUtil.closeContext(groupContext);
            JNDIUtil.closeContext(mainDirContext);
        }
    }

    /**
     * Check whether user is in the group by searching through its member attributes.
     *
     * @param userDN
     * @param groupEntry
     * @return
     * @throws UserStoreException
     */
    protected boolean isUserInRole(String userDN, SearchResult groupEntry) throws UserStoreException {

        boolean isUserInRole = false;
        try {
            Attributes groupAttributes = groupEntry.getAttributes();
            if (groupAttributes != null) {
                // get group's returned attributes
                NamingEnumeration attributes = groupAttributes.getAll();
                // loop through attributes
                while (attributes.hasMoreElements()) {
                    Attribute memberAttribute = (Attribute) attributes.next();
                    String memberAttributeName = realmConfig.getUserStoreProperty(LDAPConstants.MEMBERSHIP_ATTRIBUTE);
                    if (memberAttributeName.equalsIgnoreCase(memberAttribute.getID())) {
                        // loop through attribute values
                        for (int i = 0; i < memberAttribute.size(); i++) {
                            if (userDN.equalsIgnoreCase((String) memberAttribute.get(i))) {
                                return true;
                            }
                        }
                    }

                }

                attributes.close();
            }
        } catch (NamingException e) {
            String errorMessage =
                    "Error occurred while looping through attributes set of group: " + groupEntry.getNameInNamespace();
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        }
        return isUserInRole;
    }

    /**
     * Check whether this is the last/only user in this group.
     *
     * @param userDN
     * @param groupEntry
     * @return groupContext
     */
    protected boolean isOnlyUserInRole(String userDN, SearchResult groupEntry) throws UserStoreException {

        boolean isOnlyUserInRole = false;
        try {
            Attributes groupAttributes = groupEntry.getAttributes();
            if (groupAttributes != null) {
                NamingEnumeration attributes = groupAttributes.getAll();
                while (attributes.hasMoreElements()) {
                    Attribute memberAttribute = (Attribute) attributes.next();
                    String memberAttributeName = realmConfig.getUserStoreProperty(LDAPConstants.MEMBERSHIP_ATTRIBUTE);
                    String attributeID = memberAttribute.getID();
                    if (memberAttributeName.equals(attributeID)) {
                        if (memberAttribute.size() == 1 && userDN.equals(memberAttribute.get())) {
                            return true;
                        }
                    }

                }

                attributes.close();

            }
        } catch (NamingException e) {
            String errorMessage =
                    "Error occurred while looping through attributes set of group: " + groupEntry.getNameInNamespace();
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        }
        return isOnlyUserInRole;
    }

    protected void updateLDAPRoleName(RoleContext context, String newRoleName) throws UserStoreException {

        String roleName = context.getRoleName();
        String groupSearchFilter = ((LDAPRoleContext) context).getSearchFilter();
        String roleNameAttributeName = ((LDAPRoleContext) context).getRoleNameProperty();
        String searchBase = ((LDAPRoleContext) context).getSearchBase();

        DirContext mainContext = this.connectionSource.getContext();
        DirContext groupContext = null;
        NamingEnumeration<SearchResult> groupSearchResults = null;

        try {
            groupSearchFilter = groupSearchFilter.replace("?", escapeSpecialCharactersForFilter(roleName));
            String[] returningAttributes = { roleNameAttributeName };
            groupSearchResults = searchInGroupBase(groupSearchFilter, returningAttributes, SearchControls.SUBTREE_SCOPE,
                    mainContext, searchBase);
            SearchResult resultedGroup = null;
            while (groupSearchResults.hasMoreElements()) {
                resultedGroup = groupSearchResults.next();
            }

            if (resultedGroup == null) {
                throw new UserStoreException("Could not find user role " + roleName + " in LDAP server.");
            }

            String groupNameRDN = resultedGroup.getName();
            String newGroupNameRDN = roleNameAttributeName + "=" + newRoleName;

            groupContext = (DirContext) mainContext.lookup(escapeDNForSearch(groupSearchBase));
            groupContext.rename(groupNameRDN, newGroupNameRDN);

            String roleNameWithDomain = UserCoreUtil.addDomainToName(roleName, getMyDomainName());
            String newRoleNameWithDomain = UserCoreUtil.addDomainToName(newRoleName, getMyDomainName());
            this.userRealm.getAuthorizationManager()
                    .resetPermissionOnUpdateRole(roleNameWithDomain, newRoleNameWithDomain);
        } catch (NamingException e) {
            String errorMessage = "Error occurred while modifying the name of role: " + roleName;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(groupSearchResults);
            JNDIUtil.closeContext(groupContext);
            JNDIUtil.closeContext(mainContext);
        }
    }

    @Override
    public void doUpdateRoleName(String roleName, String newRoleName) throws UserStoreException {

        RoleContext roleContext = createRoleContext(roleName);
        updateLDAPRoleName(roleContext, newRoleName);
        if (roleContext.isShared()) {
            roleName = roleName + UserCoreConstants.TENANT_DOMAIN_COMBINER + CarbonContext.getThreadLocalCarbonContext()
                    .getTenantDomain();
            roleContext = createRoleContext(roleName);
            updateLDAPRoleName(roleContext, newRoleName);
        }
    }

    protected void deleteLDAPRole(RoleContext context) throws UserStoreException {

        String roleName = context.getRoleName();
        String groupSearchFilter = ((LDAPRoleContext) context).getSearchFilter();
        groupSearchFilter = groupSearchFilter.replace("?", escapeSpecialCharactersForFilter(context.getRoleName()));
        String[] returningAttributes = { ((LDAPRoleContext) context).getRoleNameProperty() };
        String searchBase = ((LDAPRoleContext) context).getSearchBase();

        DirContext mainDirContext = null;
        DirContext groupContext = null;
        NamingEnumeration<SearchResult> groupSearchResults = null;

        try {

            mainDirContext = this.connectionSource.getContext();
            groupSearchResults = searchInGroupBase(groupSearchFilter, returningAttributes, SearchControls.SUBTREE_SCOPE,
                    mainDirContext, searchBase);
            SearchResult resultedGroup = null;
            while (groupSearchResults.hasMoreElements()) {
                resultedGroup = groupSearchResults.next();
            }

            if (resultedGroup == null) {
                throw new UserStoreException("Could not find specified group/role - " + roleName);
            }

            groupContext = (DirContext) mainDirContext.lookup(escapeDNForSearch(groupSearchBase));
            String groupNameAttributeValue = (String) resultedGroup.getAttributes()
                    .get(realmConfig.getUserStoreProperty(LDAPConstants.GROUP_NAME_ATTRIBUTE)).get();
            String groupName = realmConfig.getUserStoreProperty(LDAPConstants.GROUP_NAME_ATTRIBUTE) + "="
                    + groupNameAttributeValue;
            if (groupNameAttributeValue.equals(roleName)) {
                groupContext.destroySubcontext(groupName);
            }
        } catch (NamingException e) {
            String errorMessage = "Error occurred while deleting the role: " + roleName;
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } finally {
            JNDIUtil.closeNamingEnumeration(groupSearchResults);
            JNDIUtil.closeContext(groupContext);
            JNDIUtil.closeContext(mainDirContext);
        }

    }

    @Override
    public void doDeleteRole(String roleName) throws UserStoreException {

        RoleContext roleContext = createRoleContext(roleName);
        deleteLDAPRole(roleContext);
        if (roleContext.isShared()) {
            roleName = roleName + UserCoreConstants.TENANT_DOMAIN_COMBINER + CarbonContext.getThreadLocalCarbonContext()
                    .getTenantDomain();
            roleContext = createRoleContext(roleName);
            deleteLDAPRole(roleContext);
        }
    }

    /**
     * Reused methods to search users with various filters
     *
     * @param searchFilter
     * @param returningAttributes
     * @param searchScope
     * @return
     */
    private NamingEnumeration<SearchResult> searchInUserBase(String searchFilter, String[] returningAttributes,
            int searchScope, DirContext rootContext) throws UserStoreException {

        if (log.isDebugEnabled()) {
            log.debug("Searching user with " + searchFilter);
        }
        String userBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        SearchControls userSearchControl = new SearchControls();
        userSearchControl.setReturningAttributes(returningAttributes);
        userSearchControl.setSearchScope(searchScope);
        NamingEnumeration<SearchResult> userSearchResults = null;

        try {
            userSearchResults = rootContext.search(escapeDNForSearch(userBase), searchFilter, userSearchControl);
        } catch (NamingException e) {
            String errorMessage = "Error occurred while searching in user base.";
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        }

        return userSearchResults;

    }

    /**
     * Reused method to search groups with various filters.
     *
     * @param searchFilter
     * @param returningAttributes
     * @param searchScope
     * @return
     */
    protected NamingEnumeration<SearchResult> searchInGroupBase(String searchFilter, String[] returningAttributes,
            int searchScope, DirContext rootContext, String searchBase) throws UserStoreException {

        SearchControls userSearchControl = new SearchControls();
        userSearchControl.setReturningAttributes(returningAttributes);
        userSearchControl.setSearchScope(searchScope);
        NamingEnumeration<SearchResult> groupSearchResults = null;
        try {
            groupSearchResults = rootContext.search(escapeDNForSearch(searchBase), searchFilter, userSearchControl);
        } catch (NamingException e) {
            String errorMessage = "Error occurred while searching in group base.";
            if (log.isDebugEnabled()) {
                log.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        }

        return groupSearchResults;
    }

    /**
     * This is to read and validate the required user store configuration for this user store
     * manager to take decisions.
     *
     * @throws UserStoreException
     */
    @Override
    protected void checkRequiredUserStoreConfigurations() throws UserStoreException {

        super.checkRequiredUserStoreConfigurations();

        String userObjectClass = realmConfig.getUserStoreProperty(LDAPConstants.USER_ENTRY_OBJECT_CLASS);
        if (userObjectClass == null || userObjectClass.equals("")) {
            throw new UserStoreException(
                    "Required UserEntryObjectClass property is not set at the LDAP configurations");
        }

        if (realmConfig.getUserStoreProperty(UserCoreConstants.RealmConfig.WRITE_GROUPS_ENABLED) != null) {
            writeGroupsEnabled = Boolean
                    .parseBoolean(realmConfig.getUserStoreProperty(UserCoreConstants.RealmConfig.WRITE_GROUPS_ENABLED));
        }

        if (log.isDebugEnabled()) {
            if (writeGroupsEnabled) {
                log.debug("WriteGroups is enabled for " + getMyDomainName());
            } else {
                log.debug("WriteGroups is disabled for " + getMyDomainName());
            }
        }

        if (!writeGroupsEnabled) {
            if (realmConfig.getUserStoreProperty(UserCoreConstants.RealmConfig.READ_GROUPS_ENABLED) != null) {
                readGroupsEnabled = Boolean.parseBoolean(
                        realmConfig.getUserStoreProperty(UserCoreConstants.RealmConfig.READ_GROUPS_ENABLED));
                log.debug("Read LDAP groups enabled: " + readGroupsEnabled);
            }
        } else {
            // Write overwrites Read
            readGroupsEnabled = true;
            log.debug("Read LDAP groups enabled: true");
        }

        emptyRolesAllowed = Boolean.parseBoolean(realmConfig.getUserStoreProperty(LDAPConstants.EMPTY_ROLES_ALLOWED));

        String groupEntryObjectClass = realmConfig.getUserStoreProperty(LDAPConstants.GROUP_ENTRY_OBJECT_CLASS);
        if (groupEntryObjectClass == null || groupEntryObjectClass.equals("")) {
            throw new UserStoreException(
                    "Required GroupEntryObjectClass property is not set at the LDAP configurations");
        }

        userSearchBase = realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE);
        groupSearchBase = realmConfig.getUserStoreProperty(LDAPConstants.GROUP_SEARCH_BASE);

    }

    private static void setAdvancedProperties() {

        // Set Advanced Properties.
        UNIQUE_ID_RW_LDAP_UM_ADVANCED_PROPERTIES.clear();

        setAdvancedProperty(BULK_IMPORT_SUPPORT, "Bulk Import Support", "true", "Bulk Import Supported",
                new Property[] { USER.getProperty(), BOOLEAN.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(UserStoreConfigConstants.emptyRolesAllowed, "Allow Empty Roles", "true",
                UserStoreConfigConstants.emptyRolesAllowedDescription,
                new Property[] { GROUP.getProperty(), BOOLEAN.getProperty(), FALSE.getProperty() });

        setAdvancedProperty(UserStoreConfigConstants.passwordHashMethod, "Password Hashing Algorithm", "PLAIN_TEXT",
                UserStoreConfigConstants.passwordHashMethodDescription,
                new Property[] { USER.getProperty(), STRING.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(MULTI_ATTRIBUTE_SEPARATOR, "Multiple Attribute Separator", ",",
                MULTI_ATTRIBUTE_SEPARATOR_DESCRIPTION,
                new Property[] { USER.getProperty(), STRING.getProperty(), FALSE.getProperty() });

        setAdvancedProperty(UserStoreConfigConstants.maxUserNameListLength, "Maximum User List Length", "100",
                UserStoreConfigConstants.maxUserNameListLengthDescription,
                new Property[] { USER.getProperty(), NUMBER.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(UserStoreConfigConstants.maxRoleNameListLength, "Maximum Role List Length", "100",
                UserStoreConfigConstants.maxRoleNameListLengthDescription,
                new Property[] { GROUP.getProperty(), NUMBER.getProperty(), FALSE.getProperty() });
        setAdvancedProperty("kdcEnabled", "Enable KDC", "false", "Whether key distribution center enabled",
                new Property[] { CONNECTION.getProperty(), BOOLEAN.getProperty(), FALSE.getProperty() });
        setAdvancedProperty("defaultRealmName", "Default Realm Name", "WSO2.ORG", "Default name for the realm",
                new Property[] { CONNECTION.getProperty(), STRING.getProperty(), FALSE.getProperty() });

        setAdvancedProperty(UserStoreConfigConstants.userRolesCacheEnabled, "Enable User Role Cache", "true",
                UserStoreConfigConstants.userRolesCacheEnabledDescription,
                new Property[] { USER.getProperty(), BOOLEAN.getProperty(), FALSE.getProperty() });

        setAdvancedProperty(UserStoreConfigConstants.connectionPoolingEnabled, "Enable LDAP Connection Pooling",
                "false", UserStoreConfigConstants.connectionPoolingEnabledDescription,
                new Property[] { CONNECTION.getProperty(), BOOLEAN.getProperty(), FALSE.getProperty() });

        setAdvancedProperty(LDAPConnectionTimeout, "LDAP Connection Timeout", "5000", LDAPConnectionTimeoutDescription,
                new Property[] { CONNECTION.getProperty(), NUMBER.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(readTimeout, "LDAP Read Timeout", "5000", readTimeoutDescription,
                new Property[] { CONNECTION.getProperty(), NUMBER.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(RETRY_ATTEMPTS, "Retry Attempts", "0",
                "Number of retries for" + " authentication in case ldap read timed out.",
                new Property[] { CONNECTION.getProperty(), NUMBER.getProperty(), FALSE.getProperty() });
        setAdvancedProperty("CountRetrieverClass", "Count Implementation", "",
                "Name of the class that implements the count functionality",
                new Property[] { CONNECTION.getProperty(), STRING.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(LDAPConstants.LDAP_ATTRIBUTES_BINARY, "LDAP binary attributes", " ",
                LDAPBinaryAttributesDescription,
                new Property[] { CONNECTION.getProperty(), STRING.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(UserStoreConfigConstants.claimOperationsSupported,
                UserStoreConfigConstants.getClaimOperationsSupportedDisplayName, "true",
                UserStoreConfigConstants.claimOperationsSupportedDescription,
                new Property[] { USER.getProperty(), BOOLEAN.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(MEMBERSHIP_ATTRIBUTE_RANGE, MEMBERSHIP_ATTRIBUTE_RANGE_DISPLAY_NAME,
                String.valueOf(MEMBERSHIP_ATTRIBUTE_RANGE_VALUE),
                "Number of maximum users of role returned by the LDAP",
                new Property[] { GROUP.getProperty(), NUMBER.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(LDAPConstants.USER_CACHE_EXPIRY_MILLISECONDS, USER_CACHE_EXPIRY_TIME_ATTRIBUTE_NAME, "",
                USER_CACHE_EXPIRY_TIME_ATTRIBUTE_DESCRIPTION,
                new Property[] { USER.getProperty(), NUMBER.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(LDAPConstants.USER_DN_CACHE_ENABLED, USER_DN_CACHE_ENABLED_ATTRIBUTE_NAME, "true",
                USER_DN_CACHE_ENABLED_ATTRIBUTE_DESCRIPTION,
                new Property[] { USER.getProperty(), BOOLEAN.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(UserStoreConfigConstants.STARTTLS_ENABLED,
                UserStoreConfigConstants.STARTTLS_ENABLED_DISPLAY_NAME, "false",
                UserStoreConfigConstants.STARTTLS_ENABLED_DESCRIPTION,
                new Property[] { CONNECTION.getProperty(), BOOLEAN.getProperty(), FALSE.getProperty() });
        /* Added for Circuit Breaker Implementation.*/
        setAdvancedProperty(UserStoreConfigConstants.CONNECTION_RETRY_COUNT, UserStoreConfigConstants
                .CONNECTION_RETRY_COUNT_DISPLAY_NAME, String.valueOf(DEFAULT_CONNECTION_RETRY_COUNT),
                UserStoreConfigConstants.CONNECTION_RETRY_COUNT_DESCRIPTION, new Property[] { CONNECTION.getProperty(),
                        NUMBER.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(UserStoreConfigConstants.CONNECTION_RETRY_DELAY,
                UserStoreConfigConstants.CONNECTION_RETRY_DELAY_DISPLAY_NAME,
                String.valueOf(UserStoreConfigConstants.DEFAULT_CONNECTION_RETRY_DELAY_IN_MILLISECONDS),
                UserStoreConfigConstants.CONNECTION_RETRY_DELAY_DESCRIPTION,
                new Property[] { CONNECTION.getProperty(), NUMBER.getProperty(), FALSE.getProperty() });

        setAdvancedProperty(UserStoreConfigConstants.immutableAttributes,
                UserStoreConfigConstants.immutableAttributesDisplayName, " ",
                UserStoreConfigConstants.immutableAttributesDescription,
                new Property[] { CONNECTION.getProperty(), STRING.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(UserStoreConfigConstants.timestampAttributes,
                UserStoreConfigConstants.timestampAttributesDisplayName, " ",
                UserStoreConfigConstants.timestampAttributesDescription,
                new Property[] { CONNECTION.getProperty(), STRING.getProperty(), FALSE.getProperty() });
        setAdvancedProperty(UserStoreConfigConstants.GROUP_ID_ENABLED,
                UserStoreConfigConstants.GROUP_ID_ENABLED_DISPLAY_NAME, Boolean.toString(true),
                UserStoreConfigConstants.GROUP_ID_ENABLED_DESCRIPTION,
                new Property[]{GROUP.getProperty(), BOOLEAN.getProperty(), TRUE.getProperty()});
        setAdvancedProperty(UserStoreConfigConstants.GROUP_CREATED_DATE_ATTRIBUTE,
                UserStoreConfigConstants.GROUP_CREATED_DATE_ATTRIBUTE_DISPLAY_NAME,
                LDAPConstants.DEFAULT_GROUP_CREATED_DATE_ATTRIBUTE,
                UserStoreConfigConstants.GROUP_CREATED_DATE_ATTRIBUTE_DESCRIPTION,
                new Property[] { GROUP.getProperty(), STRING.getProperty(), TRUE.getProperty() });
        setAdvancedProperty(UserStoreConfigConstants.GROUP_LAST_MODIFIED_DATE_ATTRIBUTE,
                UserStoreConfigConstants.GROUP_LAST_MODIFIED_DATE_ATTRIBUTE_DISPLAY_NAME,
                LDAPConstants.DEFAULT_GROUP_LAST_MODIFIED_DATE_ATTRIBUTE,
                UserStoreConfigConstants.GROUP_LAST_MODIFIED_DATE_ATTRIBUTE_DESCRIPTION,
                new Property[] { GROUP.getProperty(), STRING.getProperty(), TRUE.getProperty() });
    }

    @Override
    public Properties getDefaultUserStoreProperties() {

        Properties properties = new Properties();

        properties.setMandatoryProperties(
                Stream.concat(ReadWriteLDAPUserStoreConstants.RWLDAP_USERSTORE_PROPERTIES.stream(),
                        ReadWriteLDAPUserStoreConstants.UNIQUE_ID_RWLDAP_USERSTORE_PROPERTIES.stream())
                        .toArray(Property[]::new));
        properties.setOptionalProperties(
                ReadWriteLDAPUserStoreConstants.OPTINAL_RWLDAP_USERSTORE_PROPERTIES.toArray(new Property[0]));
        properties.setAdvancedProperties(UNIQUE_ID_RW_LDAP_UM_ADVANCED_PROPERTIES.toArray(new Property[0]));

        return properties;
    }

    private void handleException(Exception e, String userName) throws UserStoreException {

        if (e instanceof InvalidAttributeValueException) {
            String errorMessage = "One or more attribute values provided are incompatible for user : " + userName
                    + "Please check and try again.";
            if (logger.isDebugEnabled()) {
                logger.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } else if (e instanceof InvalidAttributeIdentifierException) {
            String errorMessage = "One or more attributes you are trying to add/update are not "
                    + "supported by underlying LDAP for user : " + userName;
            if (logger.isDebugEnabled()) {
                logger.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } else if (e instanceof NoSuchAttributeException) {
            String errorMessage = "One or more attributes you are trying to add/update are not "
                    + "supported by underlying LDAP for user : " + userName;
            if (logger.isDebugEnabled()) {
                logger.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } else if (e instanceof NamingException) {
            String errorMessage = "Profile information could not be updated in LDAP user store for user : " + userName;
            if (logger.isDebugEnabled()) {
                logger.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        } else if (e instanceof org.wso2.carbon.user.api.UserStoreException) {
            String errorMessage = "Error in obtaining claim mapping for user : " + userName;
            if (logger.isDebugEnabled()) {
                logger.debug(errorMessage, e);
            }
            throw new UserStoreException(errorMessage, e);
        }
    }

    /**
     * Escaping ldap DN special characters in a String value
     *
     * @param text String to replace special characters
     * @return
     */
    private String escapeSpecialCharactersForDN(String text) {

        boolean replaceEscapeCharacters = true;
        String replaceEscapeCharactersAtUserLoginString = realmConfig
                .getUserStoreProperty(UserCoreConstants.RealmConfig.PROPERTY_REPLACE_ESCAPE_CHARACTERS_AT_USER_LOGIN);

        if (replaceEscapeCharactersAtUserLoginString != null) {
            replaceEscapeCharacters = Boolean.parseBoolean(replaceEscapeCharactersAtUserLoginString);
            if (log.isDebugEnabled()) {
                log.debug("Replace escape characters configured to: " + replaceEscapeCharactersAtUserLoginString);
            }
        }

        if (replaceEscapeCharacters) {
            StringBuilder sb = new StringBuilder();
            if ((text.length() > 0) && ((text.charAt(0) == ' ') || (text.charAt(0) == '#'))) {
                sb.append('\\'); // add the leading backslash if needed
            }
            for (int i = 0; i < text.length(); i++) {
                char currentChar = text.charAt(i);
                switch (currentChar) {
                case '\\':
                    if (text.charAt(i + 1) == '*') {
                        sb.append("*");
                        i++;
                        break;
                    }
                    sb.append("\\\\");
                    break;
                case ',':
                    sb.append("\\,");
                    break;
                case '+':
                    sb.append("\\+");
                    break;
                case '"':
                    sb.append("\\\"");
                    break;
                case '<':
                    sb.append("\\<");
                    break;
                case '>':
                    sb.append("\\>");
                    break;
                case ';':
                    sb.append("\\;");
                    break;
                default:
                    sb.append(currentChar);
                }
            }
            if ((text.length() > 1) && (text.charAt(text.length() - 1) == ' ')) {
                sb.insert(sb.length() - 1, '\\'); // add the trailing backslash if needed
            }
            if (log.isDebugEnabled()) {
                log.debug("value after escaping special characters in " + text + " : " + sb.toString());
            }
            return sb.toString();
        } else {
            return text;
        }

    }

    /**
     * Escaping ldap search filter special characters in a string
     *
     * @param dnPartial String to replace special characters
     * @return
     */
    private String escapeSpecialCharactersForFilter(String dnPartial) {

        boolean replaceEscapeCharacters = true;
        dnPartial.replace("\\*", "*");
        String replaceEscapeCharactersAtUserLoginString = realmConfig
                .getUserStoreProperty(UserCoreConstants.RealmConfig.PROPERTY_REPLACE_ESCAPE_CHARACTERS_AT_USER_LOGIN);

        if (replaceEscapeCharactersAtUserLoginString != null) {
            replaceEscapeCharacters = Boolean.parseBoolean(replaceEscapeCharactersAtUserLoginString);
            if (log.isDebugEnabled()) {
                log.debug("Replace escape characters configured to: " + replaceEscapeCharactersAtUserLoginString);
            }
        }
        if (replaceEscapeCharacters) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < dnPartial.length(); i++) {
                char currentChar = dnPartial.charAt(i);
                switch (currentChar) {
                case '\\':
                    sb.append("\\5c");
                    break;
                case '*':
                    sb.append("\\2a");
                    break;
                case '(':
                    sb.append("\\28");
                    break;
                case ')':
                    sb.append("\\29");
                    break;
                case '\u0000':
                    sb.append("\\00");
                    break;
                default:
                    sb.append(currentChar);
                }
            }
            return sb.toString();
        } else {
            return dnPartial;
        }
    }

    private static void setAdvancedProperty(String name, String displayName, String value, String description,
                                            Property[] childProperties) {

        Property property = new Property(name, value, displayName + "#" + description, childProperties);
        UNIQUE_ID_RW_LDAP_UM_ADVANCED_PROPERTIES.add(property);
    }

    private Attributes getUpdatedAttributes(String userID, Map<String, List<String>> processedClaimAttributes) {

        if (processedClaimAttributes.containsKey(realmConfig.getUserStoreProperty(LDAPConstants.USER_NAME_ATTRIBUTE))) {
            removeFromUserCache(userID);
        }
        Attributes updatedAttributes = new BasicAttributes(true);
        processedClaimAttributes.entrySet().forEach(claimEntry -> {
            Attribute currentUpdatedAttribute = new BasicAttribute(claimEntry.getKey());
            // Skipping profile configuration attribute.
            if (UserCoreConstants.PROFILE_CONFIGURATION.equals(claimEntry.getKey())) {
                return;
            }
            // If updated attribute value is null, remove its values.
            if (EMPTY_ATTRIBUTE_STRING.equals(claimEntry.getValue().get(0))) {
                currentUpdatedAttribute.clear();
            } else {
                for (String claimValue : claimEntry.getValue()) {
                    if (claimValue != null && claimValue.trim().length() > 0) {
                        currentUpdatedAttribute.add(claimValue);
                    }
                }
            }
            updatedAttributes.put(currentUpdatedAttribute);
        });
        return updatedAttributes;
    }

    protected void processAttributesBeforeUpdateWithID(String userID,
                                                       Map<String, ? extends Object> userStorePropertyValues,
                                                       String profileName) {

        String immutableAttributesProperty = Optional.ofNullable(realmConfig
                .getUserStoreProperty(UserStoreConfigConstants.immutableAttributes)).orElse(StringUtils.EMPTY);

        String[] immutableAttributes = StringUtils.split(immutableAttributesProperty, ",");

        if (logger.isDebugEnabled()) {
            logger.debug("Retrieved user store properties for update: " + userStorePropertyValues);
        }

        if (ArrayUtils.isNotEmpty(immutableAttributes)) {
            if (logger.isDebugEnabled()) {
                logger.debug("Skipping Unique read only maintained default attributes: "
                        + Arrays.toString(immutableAttributes));
            }

            Arrays.stream(immutableAttributes).forEach(userStorePropertyValues::remove);
        }
    }
}
