package cz.trety.seed.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

class SettingsNoticesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun warningAndNoticesWorkWithoutBackend() {
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DataUseAndNotices()
                CredentialWarning()
            }
        }
        compose.onNodeWithText("selected provider", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("auth.json", substring = true).performScrollTo().assertIsDisplayed()
        for ((label, excerpt) in listOf(
            "Seed — GPLv3 only" to "GNU GENERAL PUBLIC LICENSE",
            "Termux — license and exceptions" to "termux/termux-app",
            "Terminal Emulator — Apache 2.0" to "Apache License",
            "fd — MIT" to "Permission is hereby granted",
            "ripgrep — MIT" to "Permission is hereby granted",
        )) {
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.waitUntil(5000) {
                compose.onAllNodesWithText(excerpt, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Close").performClick()
        }
    }
}
