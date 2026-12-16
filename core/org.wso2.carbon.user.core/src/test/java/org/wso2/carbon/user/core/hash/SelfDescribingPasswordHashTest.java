/*
 * Copyright (c) 2026, WSO2 LLC. (http://www.wso2.com).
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

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.util.Collections;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertTrue;

public class SelfDescribingPasswordHashTest {

    @Test
    public void testFormatAndParse() {

        String formatted = new SelfDescribingPasswordHash("PBKDF2", "abc+/=",
                Collections.singletonMap("pbkdf2.iteration.count", 10000)).formatAsJson();

        assertEquals(formatted, "{\"algorithm\":\"PBKDF2\",\"hash\":\"abc+/=\","
                + "\"properties\":{\"pbkdf2.iteration.count\":\"10000\"}}");
        SelfDescribingPasswordHash parsed = SelfDescribingPasswordHash.parse(formatted);
        assertEquals(parsed.getAlgorithm(), "PBKDF2");
        assertEquals(parsed.getHash(), "abc+/=");
        assertEquals(parsed.getProperties(), Collections.singletonMap("pbkdf2.iteration.count", "10000"));
    }

    @Test
    public void testFormatWithoutProperties() {

        String formatted = new SelfDescribingPasswordHash("SHA-256", "abc=", null).formatAsJson();

        assertEquals(formatted, "{\"algorithm\":\"SHA-256\",\"hash\":\"abc=\"}");
        assertTrue(SelfDescribingPasswordHash.parse(formatted).getProperties().isEmpty());
    }

    @DataProvider
    public Object[][] notInFormat() {

        return new Object[][]{{null}, {""}, {"abc="}, {"{"}, {"{}"}, {"{\"algorithm\":\"SHA-256\"}"}};
    }

    @Test(dataProvider = "notInFormat")
    public void testParseReturnsNullForValuesNotInFormat(String storedValue) {

        assertNull(SelfDescribingPasswordHash.parse(storedValue));
    }
}
