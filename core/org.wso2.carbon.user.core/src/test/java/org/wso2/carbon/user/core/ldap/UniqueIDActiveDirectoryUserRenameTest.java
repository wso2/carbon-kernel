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

package org.wso2.carbon.user.core.ldap;

import org.mockito.MockedStatic;
import org.testng.annotations.AfterClass;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import org.wso2.carbon.base.ServerConfiguration;
import org.wso2.carbon.user.api.RealmConfiguration;
import org.wso2.carbon.user.core.UserCoreConstants;
import org.wso2.carbon.user.core.UserStoreException;
import org.wso2.carbon.user.core.common.UserIdResolverCache;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.naming.CompositeName;
import javax.naming.Name;
import javax.naming.NameAlreadyBoundException;
import javax.naming.NamingEnumeration;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;
import javax.naming.ldap.LdapName;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertThrows;

/**
 * Tests the user rename of the Active Directory user store behind UserStore/enableADUserRenameWithinParent.
 */
public class UniqueIDActiveDirectoryUserRenameTest {

    private static final String DOMAIN = "TEST";
    private static final String USER_ENTRY = "CN=user1,OU=Dept";

    private static final String CARBON_HOME = "carbon.home";

    private String previousCarbonHome;
    private MockedStatic<ServerConfiguration> serverConfiguration;
    private ServerConfiguration configuration;
    private RealmConfiguration realmConfig;
    private DirContext subDirContext;
    private DirContext dirContext;
    private RenamingUserStoreManager manager;

    /**
     * Sets the protected state the rename reads without a directory connection.
     */
    private static final class RenamingUserStoreManager extends UniqueIDActiveDirectoryUserStoreManager {

        private LdapName cachedUserDn;
        private int cacheLookups;
        private int cacheClears;

        private RenamingUserStoreManager(RealmConfiguration realmConfig) {

            this.realmConfig = realmConfig;
        }

        @Override
        protected LdapName getFromUserCache(String userName) {

            cacheLookups++;
            return cachedUserDn;
        }

        @Override
        void clearUserCache() {

            cacheClears++;
        }
    }

    /**
     * Points carbon.home at the kernel distribution, which the Carbon context of the user DN cache needs.
     */
    @BeforeClass
    public void setUpCarbonHome() {

        previousCarbonHome = System.getProperty(CARBON_HOME);
        File carbonHome = new File("../../distribution/kernel/carbon-home");
        if (previousCarbonHome == null || previousCarbonHome.trim().isEmpty()) {
            System.setProperty(CARBON_HOME, carbonHome.getAbsolutePath());
        }
    }

    @AfterClass
    public void restoreCarbonHome() {

        if (previousCarbonHome == null) {
            System.clearProperty(CARBON_HOME);
        } else {
            System.setProperty(CARBON_HOME, previousCarbonHome);
        }
    }

    @BeforeMethod
    public void setUp() {

        configuration = mock(ServerConfiguration.class);
        serverConfiguration = mockStatic(ServerConfiguration.class);
        serverConfiguration.when(ServerConfiguration::getInstance).thenReturn(configuration);
        realmConfig = mock(RealmConfiguration.class);
        when(realmConfig.getUserStoreProperty(UserCoreConstants.RealmConfig.PROPERTY_DOMAIN_NAME)).thenReturn(DOMAIN);
        subDirContext = mock(DirContext.class);
        manager = new RenamingUserStoreManager(realmConfig);
    }

    @AfterMethod
    public void tearDown() {

        serverConfiguration.close();
    }

    @Test
    public void testRenameIsRelativeToSearchBaseByDefault() throws Exception {

        Map<String, String> attributes = attributes("user1 renamed");
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes, subDirContext,
                USER_ENTRY);
        assertEquals(userEntry, USER_ENTRY);
        verify(subDirContext).rename(USER_ENTRY, "CN=user1 renamed");
        verify(subDirContext, never()).rename(any(Name.class), any(Name.class));
        assertFalse(attributes.containsKey(LDAPConstants.CN));
    }

    @Test
    public void testRenameIsRelativeToSearchBaseWhenSwitchedOff() throws Exception {

        when(configuration.getFirstProperty(UserCoreConstants.PROP_ENABLE_AD_USER_RENAME_WITHIN_PARENT))
                .thenReturn("false");
        manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes("user1 renamed"), subDirContext,
                USER_ENTRY);
        verify(subDirContext).rename(USER_ENTRY, "CN=user1 renamed");
    }

    @Test
    public void testRenameWithinParent() throws Exception {

        switchOn();
        Map<String, String> attributes = attributes("user1 renamed");
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes, subDirContext,
                USER_ENTRY);
        assertEquals(userEntry, "CN=user1 renamed,OU=Dept");
        verify(subDirContext).rename(new LdapName(USER_ENTRY), new LdapName("CN=user1 renamed,OU=Dept"));
        verify(subDirContext, never()).rename(anyString(), anyString());
        assertFalse(attributes.containsKey(LDAPConstants.CN));
    }

    @Test
    public void testRenameOfUserInSearchBase() throws Exception {

        switchOn();
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes("user1 renamed"),
                subDirContext, "CN=user1");
        assertEquals(userEntry, "CN=user1 renamed");
        verify(subDirContext).rename(new LdapName("CN=user1"), new LdapName("CN=user1 renamed"));
    }

    @Test
    public void testRenameWithinNestedParent() throws Exception {

        switchOn();
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes("user1 renamed"),
                subDirContext, "CN=user1,OU=Team,OU=Dept");
        assertEquals(userEntry, "CN=user1 renamed,OU=Team,OU=Dept");
        verify(subDirContext).rename(new LdapName("CN=user1,OU=Team,OU=Dept"),
                new LdapName("CN=user1 renamed,OU=Team,OU=Dept"));
    }

    @Test
    public void testUnchangedCommonNameIsNotRenamed() throws Exception {

        switchOn();
        Map<String, String> attributes = attributes("user1");
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes, subDirContext,
                USER_ENTRY);
        assertEquals(userEntry, USER_ENTRY);
        verify(subDirContext, never()).rename(any(Name.class), any(Name.class));
        verify(subDirContext, never()).rename(anyString(), anyString());
        assertFalse(attributes.containsKey(LDAPConstants.CN));
    }

    @Test
    public void testCaseOnlyChangeIsRenamed() throws Exception {

        switchOn();
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes("User1"),
                subDirContext, USER_ENTRY);
        assertEquals(userEntry, "CN=User1,OU=Dept");
        verify(subDirContext).rename(new LdapName(USER_ENTRY), new LdapName("CN=User1,OU=Dept"));
    }

    @Test
    public void testSpecialCharactersAreEscaped() throws Exception {

        switchOn();
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes("Doe, J + Co"),
                subDirContext, USER_ENTRY);
        LdapName newName = new LdapName(userEntry);
        assertEquals(newName.size(), 2);
        assertEquals(newName.getRdn(1).getValue(), "Doe, J + Co");
        verify(subDirContext).rename(new LdapName(USER_ENTRY), newName);
    }

    @Test
    public void testCompositeNameSpecialCharactersAreEscaped() throws Exception {

        switchOn();
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes("a/b \"c\""),
                subDirContext, USER_ENTRY);
        LdapName newName = new LdapName(new CompositeName(userEntry).get(0));
        assertEquals(newName.getRdn(1).getValue(), "a/b \"c\"");
        verify(subDirContext).rename(new LdapName(USER_ENTRY), newName);
    }

    @Test
    public void testEscapedCurrentNameIsRecognisedAsUnchanged() throws Exception {

        switchOn();
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes("Doe, J"),
                subDirContext, "CN=Doe\\, J,OU=Dept");
        assertEquals(userEntry, "CN=Doe\\, J,OU=Dept");
        verify(subDirContext, never()).rename(any(Name.class), any(Name.class));
    }

    @Test
    public void testCommonNameGivenAsList() throws Exception {

        switchOn();
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(LDAPConstants.CN, Collections.singletonList("user1 renamed"));
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes, subDirContext,
                USER_ENTRY);
        assertEquals(userEntry, "CN=user1 renamed,OU=Dept");
        verify(subDirContext).rename(new LdapName(USER_ENTRY), new LdapName("CN=user1 renamed,OU=Dept"));
    }

    @Test
    public void testCommonNameMappedInUpperCase() throws Exception {

        switchOn();
        Map<String, String> attributes = new HashMap<>();
        attributes.put(LDAPConstants.CN_CAPITALIZED, "user1 renamed");
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes, subDirContext,
                USER_ENTRY);
        assertEquals(userEntry, "CN=user1 renamed,OU=Dept");
        verify(subDirContext).rename(new LdapName(USER_ENTRY), new LdapName("CN=user1 renamed,OU=Dept"));
        assertFalse(attributes.containsKey(LDAPConstants.CN_CAPITALIZED));
    }

    @Test
    public void testCommonNameMappedInUpperCaseIsLeftAloneByDefault() throws Exception {

        Map<String, String> attributes = new HashMap<>();
        attributes.put(LDAPConstants.CN_CAPITALIZED, "user1 renamed");
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes, subDirContext,
                USER_ENTRY);
        assertEquals(userEntry, USER_ENTRY);
        verify(subDirContext, never()).rename(any(Name.class), any(Name.class));
        verify(subDirContext, never()).rename(anyString(), anyString());
        assertEquals(attributes.get(LDAPConstants.CN_CAPITALIZED), "user1 renamed");
    }

    @Test
    public void testUpdateWithoutCommonName() throws Exception {

        switchOn();
        Map<String, String> attributes = new HashMap<>();
        attributes.put("givenName", "User");
        String userEntry = manager.handleLdapUserIdAttributeChangesAndGetUserEntry(attributes, subDirContext,
                USER_ENTRY);
        assertEquals(userEntry, USER_ENTRY);
        verify(subDirContext, never()).rename(any(Name.class), any(Name.class));
        verify(subDirContext, never()).rename(anyString(), anyString());
    }

    @Test
    public void testUserDnCacheNameIsPerInstanceByDefault() {

        assertEquals(manager.getUserDnCacheNameSuffix(), String.valueOf(manager.hashCode()));
    }

    @Test
    public void testUserDnCacheNameIsTheDomainName() {

        switchOn();
        assertEquals(manager.getUserDnCacheNameSuffix(), DOMAIN);
    }

    @Test
    public void testUserDnCacheNameOfThePrimaryUserStore() {

        switchOn();
        when(realmConfig.getUserStoreProperty(UserCoreConstants.RealmConfig.PROPERTY_DOMAIN_NAME)).thenReturn(null);
        assertEquals(manager.getUserDnCacheNameSuffix(), UserCoreConstants.PRIMARY_DEFAULT_DOMAIN_NAME);
    }

    @Test
    public void testCachedUserDnIsNotConsultedByDefault() throws Exception {

        manager.putToUserCache("user1", new LdapName("CN=user1,OU=Dept,DC=example,DC=com"));
        assertEquals(manager.cacheLookups, 0);
    }

    @Test
    public void testCachedUserDnIsConsultedBeforeThePut() throws Exception {

        switchOn();
        manager.cachedUserDn = new LdapName("CN=user1,OU=Dept,DC=example,DC=com");
        manager.putToUserCache("user1", new LdapName("CN=user1,OU=Dept,DC=example,DC=com"));
        assertEquals(manager.cacheLookups, 1);
    }

    @Test
    public void testContextsAreClosedWhenTheRenameFails() throws Exception {

        switchOn();
        mockDirectory();
        doThrow(new NameAlreadyBoundException()).when(subDirContext).rename(any(Name.class), any(Name.class));
        assertThrows(UserStoreException.class,
                () -> manager.doSetUserAttributesWithID("id1", attributes("user2"), "default"));
        verifyContextsClosedOnce();
        verify(subDirContext, never()).modifyAttributes(anyString(), anyInt(), any(Attributes.class));
    }

    @Test
    public void testContextsAreClosedWhenTheRenameFailsOnTheListPath() throws Exception {

        switchOn();
        mockDirectory();
        doThrow(new NameAlreadyBoundException()).when(subDirContext).rename(any(Name.class), any(Name.class));
        Map<String, List<String>> replace = new HashMap<>();
        replace.put(LDAPConstants.CN, Collections.singletonList("user2"));
        assertThrows(UserStoreException.class, () -> manager.doSetUserAttributesWithID("id1", new HashMap<>(),
                new HashMap<>(), replace, "default"));
        verifyContextsClosedOnce();
    }

    @Test
    public void testContextsAreClosedWhenTheRenameFailsWithTheSwitchOff() throws Exception {

        mockDirectory();
        doThrow(new NameAlreadyBoundException()).when(subDirContext).rename(anyString(), anyString());
        assertThrows(UserStoreException.class,
                () -> manager.doSetUserAttributesWithID("id1", attributes("user2"), "default"));
        verifyContextsClosedOnce();
    }

    @Test
    public void testContextsAreClosedOnceAfterAnUpdate() throws Exception {

        switchOn();
        mockDirectory();
        manager.doSetUserAttributesWithID("id1", attributes("user1"), "default");
        verify(subDirContext).modifyAttributes(eq(USER_ENTRY), eq(DirContext.REPLACE_ATTRIBUTE),
                any(Attributes.class));
        verifyContextsClosedOnce();
    }

    @Test
    public void testNullCommonNameIsRejected() throws Exception {

        switchOn();
        manager.connectionSource = mock(LDAPConnectionContext.class);
        assertThrows(UserStoreException.class,
                () -> manager.doSetUserAttributeWithID("id1", LDAPConstants.CN, null, "default"));
        assertThrows(UserStoreException.class,
                () -> manager.doSetUserAttributeWithID("id1", LDAPConstants.CN_CAPITALIZED, null, "default"));
        verifyNoInteractions(manager.connectionSource);
    }

    @Test
    public void testNullCommonNameIsNotRejectedByDefault() throws Exception {

        mockDirectory();
        manager.doSetUserAttributeWithID("id1", LDAPConstants.CN_CAPITALIZED, null, "default");
        verify(manager.connectionSource).getContext();
    }

    @Test
    public void testUserDnCacheIsClearedAfterARename() throws Exception {

        switchOn();
        mockDirectory();
        try (MockedStatic<UserIdResolverCache> resolverCache = mockUserIdResolverCache()) {
            manager.doSetUserAttributesWithID("id1", attributes("user2"), "default");
        }
        assertEquals(manager.cacheClears, 1);
    }

    @Test
    public void testUserDnCacheIsClearedAfterASingleAttributeRename() throws Exception {

        switchOn();
        mockDirectory();
        try (MockedStatic<UserIdResolverCache> resolverCache = mockUserIdResolverCache()) {
            manager.doSetUserAttributeWithID("id1", LDAPConstants.CN, "user2", "default");
        }
        assertEquals(manager.cacheClears, 1);
    }

    @Test
    public void testUserDnCacheIsNotClearedForAnUnchangedCommonName() throws Exception {

        switchOn();
        mockDirectory();
        manager.doSetUserAttributesWithID("id1", attributes("user1"), "default");
        assertEquals(manager.cacheClears, 0);
    }

    @Test
    public void testUserDnCacheIsNotClearedByDefault() throws Exception {

        mockDirectory();
        manager.doSetUserAttributesWithID("id1", attributes("user2"), "default");
        assertEquals(manager.cacheClears, 0);
    }

    private void mockDirectory() throws Exception {

        when(realmConfig.getUserStoreProperty(LDAPConstants.USER_SEARCH_BASE)).thenReturn("DC=example,DC=com");
        when(realmConfig.getUserStoreProperty(LDAPConstants.USER_ID_SEARCH_FILTER))
                .thenReturn("(&(objectClass=user)(uid=?))");
        when(realmConfig.getUserStoreProperty(LDAPConstants.USER_ID_ATTRIBUTE)).thenReturn("uid");
        dirContext = mock(DirContext.class);
        NamingEnumeration<SearchResult> results = mock(NamingEnumeration.class);
        when(results.hasMore()).thenReturn(true);
        when(results.next()).thenReturn(new SearchResult(USER_ENTRY, null, null));
        when(dirContext.search(any(Name.class), anyString(), any(SearchControls.class))).thenReturn(results);
        when(dirContext.lookup(any(Name.class))).thenReturn(subDirContext);
        manager.connectionSource = mock(LDAPConnectionContext.class);
        when(manager.connectionSource.getContext()).thenReturn(dirContext);
    }

    private MockedStatic<UserIdResolverCache> mockUserIdResolverCache() {

        MockedStatic<UserIdResolverCache> resolverCache = mockStatic(UserIdResolverCache.class);
        resolverCache.when(UserIdResolverCache::getInstance).thenReturn(mock(UserIdResolverCache.class));
        return resolverCache;
    }

    private void verifyContextsClosedOnce() throws Exception {

        verify(subDirContext, times(1)).close();
        verify(dirContext, times(1)).close();
    }

    private void switchOn() {

        when(configuration.getFirstProperty(UserCoreConstants.PROP_ENABLE_AD_USER_RENAME_WITHIN_PARENT))
                .thenReturn("true");
    }

    private Map<String, String> attributes(String commonName) {

        Map<String, String> attributes = new HashMap<>();
        attributes.put(LDAPConstants.CN, commonName);
        return attributes;
    }
}
