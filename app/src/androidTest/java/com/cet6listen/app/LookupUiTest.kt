package com.cet6listen.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LookupUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun appShowsOfflineEntryAndItsSavedCopy() {
        val input = compose.onNodeWithTag("lookup-input")
        input.performTextReplacement("ADAPTED")
        input.performImeAction()
        compose.waitUntil(45_000) { compose.onAllNodesWithText("已存入单词本").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("六级词汇").assertIsDisplayed()
        compose.onNodeWithText("adapt").assertIsDisplayed()
        compose.onNodeWithText("单词本").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("adapt").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("adapt").onFirst().assertIsDisplayed()
    }
}
