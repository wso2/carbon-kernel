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

import com.google.gson.JsonObject;
import org.apache.commons.lang.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.user.core.exceptions.PasswordHashingClientException;
import org.wso2.carbon.user.core.exceptions.PasswordHashingException;
import org.wso2.carbon.user.core.internal.UserStoreMgtDataHolder;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.LEGACY_PASSWORD_HASH_ALGORITHM_PROPERTIES;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.LEGACY_PASSWORD_HASH_DIGEST_FUNCTION;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_ALGORITHM_PROPERTIES;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_DIGEST_FUNCTION;
import static org.wso2.carbon.user.core.UserCoreConstants.RealmConfig.PASSWORD_HASH_METHOD_PLAIN_TEXT;

/**
 * Hashes passwords in the self-describing format and verifies stored values in any format.
 * <p>
 * A new hash records the algorithm and parameters that produced it. A self-describing value is
 * verified with the algorithm and parameters it records, and a legacy value with the legacy
 * algorithm. The hashing itself is done by {@link PasswordHashProcessor} instances.
 * </p>
 */
public class SelfDescribingPasswordHashProcessor {

    private static final Log log = LogFactory.getLog(SelfDescribingPasswordHashProcessor.class);

    // The size of UM_USER_PASSWORD in the shipped database scripts.
    public static final int MAX_STORED_HASH_LENGTH = 255;

    private final PasswordHashProcessor passwordHashProcessor;
    private final PasswordHashProcessor legacyPasswordHashProcessor;
    private final boolean legacyPlainText;

    /**
     * Creates the processor for the configured algorithm, and for the legacy algorithm when one is set.
     *
     * @param hashConfigProperties The user store properties.
     * @throws PasswordHashingException If the configuration is not supported or a provider fails to initialize.
     */
    public SelfDescribingPasswordHashProcessor(Map<String, String> hashConfigProperties)
            throws PasswordHashingException {

        String digestFunction = hashConfigProperties.get(PASSWORD_HASH_DIGEST_FUNCTION);
        // Plain text is not a hash and has nothing to describe.
        if (digestFunction == null || PASSWORD_HASH_METHOD_PLAIN_TEXT.equals(digestFunction)) {
            throw new PasswordHashingClientException("A self-describing password hash needs a hashing "
                    + "algorithm, but the configured algorithm is: " + digestFunction);
        }
        this.passwordHashProcessor = new PasswordHashProcessor(hashConfigProperties);

        String legacyDigestFunction = hashConfigProperties.get(LEGACY_PASSWORD_HASH_DIGEST_FUNCTION);
        if (StringUtils.isBlank(legacyDigestFunction)) {
            this.legacyPasswordHashProcessor = passwordHashProcessor;
            this.legacyPlainText = false;
        } else {
            Map<String, String> legacyConfig = new HashMap<>(hashConfigProperties);
            legacyConfig.put(PASSWORD_HASH_DIGEST_FUNCTION, legacyDigestFunction);
            legacyConfig.remove(PASSWORD_HASH_ALGORITHM_PROPERTIES);
            String legacyProperties = hashConfigProperties.get(LEGACY_PASSWORD_HASH_ALGORITHM_PROPERTIES);
            if (StringUtils.isNotBlank(legacyProperties)) {
                legacyConfig.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, legacyProperties);
            }
            this.legacyPasswordHashProcessor = new PasswordHashProcessor(legacyConfig);
            this.legacyPlainText = PASSWORD_HASH_METHOD_PLAIN_TEXT.equals(legacyDigestFunction);
        }
    }

    /**
     * Hashes a password with the configured algorithm, in the self-describing format.
     *
     * @param password  The password.
     * @param saltValue The salt, or null.
     * @return The value to store.
     * @throws PasswordHashingException If hashing fails or the value does not fit the password column.
     */
    public String hashPassword(Object password, String saltValue) throws PasswordHashingException {

        String algorithm = passwordHashProcessor.getAlgorithm();
        String hash = passwordHashProcessor.hashPassword(password, saltValue);
        String storedHash = new SelfDescribingHash(algorithm,
                shortenProperties(algorithm, passwordHashProcessor.getHashParameters()), hash).format();
        if (storedHash.length() > MAX_STORED_HASH_LENGTH) {
            throw new PasswordHashingClientException("The password hash is " + storedHash.length()
                    + " characters, which exceeds the " + MAX_STORED_HASH_LENGTH + " the password column holds. "
                    + "Configure a shorter hash for " + algorithm + ".");
        }
        return storedHash;
    }

    /**
     * Verifies a password against a stored value in any format.
     *
     * @param password    The password.
     * @param storedValue The stored value.
     * @param saltValue   The salt, or null.
     * @return True if the password matches.
     * @throws PasswordHashingException If verification fails at runtime.
     */
    public boolean validatePassword(Object password, String storedValue, String saltValue)
            throws PasswordHashingException {

        SelfDescribingHash storedHash = SelfDescribingHash.parse(storedValue);
        if (storedHash.isSelfDescribing()) {
            PasswordHashProcessor processor = getProcessorForStoredHash(storedHash);
            return processor != null && processor.validatePassword(password, storedHash.getValue(), saltValue);
        }
        // A plain-text store compares its values literally, even one such as "{hello" that is not valid JSON.
        if (storedHash.isLegacy() || (legacyPlainText && storedValue != null)) {
            return legacyPasswordHashProcessor.validatePassword(password, storedValue, saltValue);
        }
        return false;
    }

    /**
     * Indicates whether a stored hash has the algorithm and properties that hashPassword writes now.
     *
     * @param storedHash The stored self-describing hash.
     * @return True if the hash is current.
     */
    public boolean isCurrent(SelfDescribingHash storedHash) {

        String algorithm = passwordHashProcessor.getAlgorithm();
        return algorithm.equals(storedHash.getAlgorithm()) && storedHash.getProperties()
                .equals(shortenProperties(algorithm, passwordHashProcessor.getHashParameters()));
    }

    /**
     * Verifies a password against a self-describing hash with the algorithm and properties the hash records.
     * This needs no configured algorithm, so a value stays verifiable after the format is turned off.
     *
     * @param password   The password.
     * @param storedHash The stored self-describing hash.
     * @param saltValue  The salt, or null.
     * @return True if the password matches.
     * @throws PasswordHashingException If verification fails at runtime.
     */
    public static boolean validateStoredHash(Object password, SelfDescribingHash storedHash, String saltValue)
            throws PasswordHashingException {

        PasswordHashProcessor processor = createProcessorForStoredHash(storedHash);
        return processor != null && processor.validatePassword(password, storedHash.getValue(), saltValue);
    }

    /**
     * Returns the processor that verifies a stored hash: the configured one when the algorithm and properties
     * match, otherwise one built from the algorithm and properties the hash records.
     *
     * @param storedHash The stored self-describing hash.
     * @return The processor, or null when the algorithm is plain text or unknown.
     * @throws PasswordHashingException If the processor cannot be initialized.
     */
    private PasswordHashProcessor getProcessorForStoredHash(SelfDescribingHash storedHash)
            throws PasswordHashingException {

        return isCurrent(storedHash) ? passwordHashProcessor : createProcessorForStoredHash(storedHash);
    }

    /**
     * Builds a processor from the algorithm and properties a stored hash records.
     *
     * @param storedHash The stored self-describing hash.
     * @return The processor, or null when the algorithm is plain text or unknown.
     * @throws PasswordHashingException If the processor cannot be initialized.
     */
    private static PasswordHashProcessor createProcessorForStoredHash(SelfDescribingHash storedHash)
            throws PasswordHashingException {

        String algorithm = storedHash.getAlgorithm();
        // Plain text is not a hash, so a stored value naming it must never verify.
        if (PASSWORD_HASH_METHOD_PLAIN_TEXT.equals(algorithm)) {
            return null;
        }

        Map<String, String> config = new HashMap<>();
        config.put(PASSWORD_HASH_DIGEST_FUNCTION, algorithm);
        HashProviderFactory factory = UserStoreMgtDataHolder.getInstance().getHashProviderFactory(algorithm);
        if (factory != null) {
            JsonObject properties = new JsonObject();
            expandProperties(algorithm, storedHash.getProperties(), factory.getHashProviderConfigProperties())
                    .forEach(properties::addProperty);
            config.put(PASSWORD_HASH_ALGORITHM_PROPERTIES, properties.toString());
        } else if (!isMessageDigest(algorithm)) {
            // An unknown algorithm fails rather than being retried as legacy.
            if (log.isDebugEnabled()) {
                log.debug("No hashing algorithm found for the stored password hash: " + algorithm);
            }
            return null;
        }
        return new PasswordHashProcessor(config);
    }

    /*
     * Properties are stored without the "<algorithm>." prefix their names carry, since the algorithm
     * is already recorded. A name without that prefix is kept as it is.
     */
    private static Map<String, String> shortenProperties(String algorithm, Map<String, String> properties) {

        String prefix = algorithm.toLowerCase(Locale.ROOT) + ".";
        Map<String, String> shortened = new LinkedHashMap<>();
        properties.forEach((name, value) ->
                shortened.put(name.startsWith(prefix) ? name.substring(prefix.length()) : name, value));
        return shortened;
    }

    /*
     * Restores the prefix only for names the provider accepts with it, since a provider reads only
     * the names it declares.
     */
    private static Map<String, String> expandProperties(String algorithm, Map<String, String> properties,
                                                        Set<String> providerProperties) {

        if (providerProperties == null) {
            providerProperties = Collections.emptySet();
        }
        String prefix = algorithm.toLowerCase(Locale.ROOT) + ".";
        Map<String, String> expanded = new LinkedHashMap<>();
        for (Map.Entry<String, String> property : properties.entrySet()) {
            String fullName = prefix + property.getKey();
            expanded.put(providerProperties.contains(fullName) ? fullName : property.getKey(), property.getValue());
        }
        return expanded;
    }

    private static boolean isMessageDigest(String algorithm) {

        try {
            MessageDigest.getInstance(algorithm);
            return true;
        } catch (NoSuchAlgorithmException e) {
            return false;
        }
    }
}
