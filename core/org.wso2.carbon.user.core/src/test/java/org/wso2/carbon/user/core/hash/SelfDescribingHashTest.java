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

import org.testng.annotations.Test;
import org.wso2.carbon.user.core.BaseTestCase;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Unit tests for SelfDescribingHash.
 */
public class SelfDescribingHashTest extends BaseTestCase {

    @Test
    public void testParseSelfDescribingHash() {

        SelfDescribingHash hash = SelfDescribingHash.parse(
                "{\"algorithm\":\"PBKDF2\",\"hash\":\"payload\",\"properties\":{\"iteration.count\":\"10000\"}}");

        assertTrue(hash.isSelfDescribing());
        assertEquals("PBKDF2", hash.getAlgorithm());
        assertEquals("payload", hash.getValue());
        assertEquals("10000", hash.getProperties().get("iteration.count"));
    }

    @Test
    public void testParseHashWithoutProperties() {

        SelfDescribingHash hash = SelfDescribingHash.parse("{\"algorithm\":\"SHA-256\",\"hash\":\"payload\"}");

        assertTrue(hash.isSelfDescribing());
        assertTrue(hash.getProperties().isEmpty());
    }

    @Test
    public void testParseBcryptValueKeepsItsCharacters() {

        SelfDescribingHash hash = SelfDescribingHash.parse(
                "{\"algorithm\":\"BCRYPT\",\"hash\":\"$2a$10$N9qo8uLOickgx2ZMRZoMye\"}");

        assertEquals("$2a$10$N9qo8uLOickgx2ZMRZoMye", hash.getValue());
    }

    @Test
    public void testParseLegacyValues() {

        // A base64 hash, and values that parse as JSON but are not objects, are all legacy.
        for (String storedValue : new String[]{"d8/vswX7Q/vN9YMHtSCI1bnKDgik333qVmQQm6XdcOk=", "plainpassword",
                "12345", "true", "null", "\"quoted\"", "[1,2]", ""}) {
            SelfDescribingHash hash = SelfDescribingHash.parse(storedValue);

            assertTrue(storedValue, hash.isLegacy());
            assertEquals(storedValue, storedValue, hash.getValue());
            assertNull(storedValue, hash.getAlgorithm());
        }
    }

    @Test
    public void testParseMalformedValues() {

        for (String storedValue : new String[]{
                "{hello",
                "{\"algorithm\":\"PBKDF2\",\"hash\":",
                "{\"algorithm\":\"PBKDF2\"}",
                "{\"hash\":\"payload\"}",
                "{\"algorithm\":\"  \",\"hash\":\"payload\"}",
                "{algorithm:PBKDF2,hash:payload}",
                "{\"algorithm\":\"PBKDF2\",\"hash\":\"payload\"} extra"}) {
            SelfDescribingHash hash = SelfDescribingHash.parse(storedValue);

            assertTrue(storedValue, hash.isMalformed());
            assertNull(storedValue, hash.getValue());
        }
        assertTrue(SelfDescribingHash.parse(null).isMalformed());
    }

    @Test
    public void testFormat() {

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("iteration.count", 10000);
        properties.put("prf", "PBKDF2WithHmacSHA256");

        String stored = new SelfDescribingHash("PBKDF2", properties, "payload").format();

        // Parameters are written as strings, the form a provider accepts back.
        assertEquals("{\"algorithm\":\"PBKDF2\",\"hash\":\"payload\","
                + "\"properties\":{\"iteration.count\":\"10000\",\"prf\":\"PBKDF2WithHmacSHA256\"}}", stored);
    }

    @Test
    public void testFormatLeavesOutEmptyProperties() {

        assertEquals("{\"algorithm\":\"SHA-256\",\"hash\":\"payload\"}",
                new SelfDescribingHash("SHA-256", Collections.emptyMap(), "payload").format());
        assertEquals("{\"algorithm\":\"SHA-256\",\"hash\":\"payload\"}",
                new SelfDescribingHash("SHA-256", null, "payload").format());
    }

    @Test
    public void testFormatKeepsBase64Padding() {

        String payload = "sJ9p0xKcXUbYq3wVfTnM2hLgR8eZ5aDvC1kN7iPuO4s=";

        String stored = new SelfDescribingHash("PBKDF2", null, payload).format();

        assertFalse(stored.contains("\\u003d"));
        assertEquals(payload, SelfDescribingHash.parse(stored).getValue());
    }

    @Test
    public void testRoundTrip() {

        SelfDescribingHash hash = SelfDescribingHash.parse(
                new SelfDescribingHash("BCRYPT", Collections.singletonMap("cost.factor", 12), "payload").format());

        assertTrue(hash.isSelfDescribing());
        assertEquals("BCRYPT", hash.getAlgorithm());
        assertEquals("payload", hash.getValue());
        assertEquals("12", hash.getProperties().get("cost.factor"));
    }

    @Test
    public void testParseReadsABareNumberPropertyAsAString() {

        SelfDescribingHash hash = SelfDescribingHash.parse(
                "{\"algorithm\":\"PBKDF2\",\"hash\":\"payload\",\"properties\":{\"iteration.count\":10000}}");

        assertEquals("10000", hash.getProperties().get("iteration.count"));
    }

    @Test(expectedExceptions = IllegalStateException.class)
    public void testLegacyHashCannotBeFormatted() {

        SelfDescribingHash.parse("legacy-value").format();
    }
}
