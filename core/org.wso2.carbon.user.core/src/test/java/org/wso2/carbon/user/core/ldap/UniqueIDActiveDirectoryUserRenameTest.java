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
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import org.wso2.carbon.base.ServerConfiguration;
import org.wso2.carbon.user.api.RealmConfiguration;
import org.wso2.carbon.user.core.UserCoreConstants;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import javax.naming.Name;
import javax.naming.directory.DirContext;
import javax.naming.ldap.LdapName;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;

/**
 * Tests the user rename of the Active Directory user store behind UserStore/enableADUserRenameWithinParent.
 */
public class UniqueIDActiveDirectoryUserRenameTest {

    private static final String DOMAIN = "TEST";
    private static final String USER_ENTRY = "CN=user1,OU=Dept";

    private MockedStatic<ServerConfiguration> serverConfiguration;
    private ServerConfiguration configuration;
    private RealmConfiguration realmConfig;
    private DirContext subDirContext;
    private RenamingUserStoreManager manager;

    /**
     * Sets the protected state the rename reads without a directory connection.
     */
    private static final class RenamingUserStoreManager extends UniqueIDActiveDirectoryUserStoreManager {

        private RenamingUserStoreManager(RealmConfiguration realmConfig) {

            this.realmConfig = realmConfig;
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
