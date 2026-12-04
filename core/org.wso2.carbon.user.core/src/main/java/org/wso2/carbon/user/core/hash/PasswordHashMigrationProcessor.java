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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.wso2.carbon.user.core.exceptions.PasswordHashingException;

/**
 * Moves verified password hashes to the configured algorithm and parameters.
 * <p>
 * A stored value is upgraded when it is legacy, or self-describing with another algorithm or other
 * properties. The new value is returned for the caller to store.
 * </p>
 */
public class PasswordHashMigrationProcessor {

    private static final Log log = LogFactory.getLog(PasswordHashMigrationProcessor.class);

    private final SelfDescribingPasswordHashProcessor selfDescribingPasswordHashProcessor;

    /**
     * Creates the processor on top of the one that writes and verifies self-describing hashes.
     *
     * @param selfDescribingPasswordHashProcessor The processor for the configured algorithm.
     */
    public PasswordHashMigrationProcessor(SelfDescribingPasswordHashProcessor selfDescribingPasswordHashProcessor) {

        this.selfDescribingPasswordHashProcessor = selfDescribingPasswordHashProcessor;
    }

    /**
     * Indicates whether a stored value was not produced by the configured algorithm and parameters.
     *
     * @param storedValue The stored value.
     * @return True for a legacy value or an outdated self-describing hash; false for a current or malformed one.
     */
    public boolean needsUpgrade(String storedValue) {

        SelfDescribingHash storedHash = SelfDescribingHash.parse(storedValue);
        return storedHash.isLegacy()
                || (storedHash.isSelfDescribing() && !selfDescribingPasswordHashProcessor.isCurrent(storedHash));
    }

    /**
     * Hashes a password again with the configured algorithm when its stored value needs an upgrade.
     *
     * @param password    The password, already verified by the caller.
     * @param storedValue The stored value it was verified against.
     * @param saltValue   The stored salt, kept for the new hash.
     * @return The value to store, or null when nothing should be written.
     * @throws PasswordHashingException If hashing fails.
     */
    public String upgradePassword(Object password, String storedValue, String saltValue)
            throws PasswordHashingException {

        // Without a salt, a salted algorithm such as PBKDF2 cannot hash, so the value is left as it is.
        if (saltValue == null) {
            if (log.isDebugEnabled()) {
                log.debug("Password hash upgrade skipped, because the user store does not store salts.");
            }
            return null;
        }
        if (!needsUpgrade(storedValue)) {
            return null;
        }
        // Verified again here, so a password accepted only by an overridden validatePassword never replaces it.
        if (!selfDescribingPasswordHashProcessor.validatePassword(password, storedValue, saltValue)) {
            return null;
        }
        return selfDescribingPasswordHashProcessor.hashPassword(password, saltValue);
    }
}
