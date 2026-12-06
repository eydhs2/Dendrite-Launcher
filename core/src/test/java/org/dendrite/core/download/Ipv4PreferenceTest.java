package org.dendrite.core.download;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link Ipv4Preference} 的取值判定：默认开、显式 0/false/off 才关。 */
class Ipv4PreferenceTest {

    @Test
    void defaultsToEnabledWhenEnvIsMissingOrBlank() {
        assertFalse(Ipv4Preference.disabled(null));
        assertFalse(Ipv4Preference.disabled(""));
        assertFalse(Ipv4Preference.disabled("   "));
    }

    @Test
    void acceptsCommonDisableSpellingsCaseInsensitively() {
        for (String value : new String[]{"0", "false", "FALSE", "off", "no", "disable", " disabled "}) {
            assertTrue(Ipv4Preference.disabled(value), "应视为关闭：" + value);
        }
    }

    @Test
    void unknownOrTruthyValuesKeepItEnabled() {
        for (String value : new String[]{"1", "true", "yes", "on", "auto", "maybe"}) {
            assertFalse(Ipv4Preference.disabled(value), "应视为开启：" + value);
        }
    }

    @Test
    void respectsExplicitJvmPropertyAndEnvOverride() {
        assertTrue(Ipv4Preference.shouldApply(null, null), "默认应写入");
        assertFalse(Ipv4Preference.shouldApply("0", null), "环境变量显式关闭不应写入");
        assertFalse(Ipv4Preference.shouldApply(null, "true"), "JVM 已显式设置则不覆盖");
        assertFalse(Ipv4Preference.shouldApply(null, "false"), "JVM 显式 false 也不覆盖");
    }
}
