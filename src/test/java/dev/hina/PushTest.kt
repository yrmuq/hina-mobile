package dev.hina

import org.junit.Assert.assertEquals
import org.junit.Test

class PushTest {
    @Test
    fun selectsDevAppIdOnlyForDevBuildsWhenPresent() {
        assertEquals(
            "1:123:android:dev",
            PushManager.selectFirebaseAppId("1:123:android:rel", "1:123:android:dev", true),
        )
        assertEquals(
            "1:123:android:rel",
            PushManager.selectFirebaseAppId("1:123:android:rel", "1:123:android:dev", false),
        )
        assertEquals(
            "1:123:android:rel",
            PushManager.selectFirebaseAppId("1:123:android:rel", "   ", true),
        )
    }
}
