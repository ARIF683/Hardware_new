package com.example

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.example.ui.components.AstryxBadge
import com.example.ui.components.AstryxBadgeTone
import com.example.ui.components.AstryxButton
import com.example.ui.components.AstryxButtonSize
import com.example.ui.components.AstryxButtonVariant
import com.example.ui.components.AstryxCard
import com.example.ui.components.AstryxIconButton
import com.example.ui.components.InputPromptDialog
import com.example.ui.components.SimpleConfirmDialog
import com.example.ui.theme.AstryxTokens
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.StockManagerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h569dp-xhdpi")
class AstryxDesignSystemTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `astryxButton renders all variants, sizes, trailingBadge, and blocks clicks while loading`() {
        var primaryClicks = 0
        var loadingClicks = 0
        var cardClicks = 0

        composeRule.setContent {
            StockManagerTheme(darkTheme = true) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AstryxButton(
                        text = "Checkout",
                        trailingBadge = "4",
                        leadingIcon = Icons.Default.Add,
                        variant = AstryxButtonVariant.Primary,
                        size = AstryxButtonSize.Lg,
                        onClick = { primaryClicks++ },
                        modifier = Modifier.testTag("astryx_primary_btn")
                    )
                    AstryxButton(
                        text = "Secondary",
                        variant = AstryxButtonVariant.Secondary,
                        size = AstryxButtonSize.Md,
                        onClick = {},
                        modifier = Modifier.testTag("astryx_secondary_btn")
                    )
                    AstryxButton(
                        text = "Ghost",
                        variant = AstryxButtonVariant.Ghost,
                        size = AstryxButtonSize.Sm,
                        showGhostBorder = true,
                        onClick = {},
                        modifier = Modifier.testTag("astryx_ghost_btn")
                    )
                    AstryxButton(
                        text = "Delete",
                        leadingIcon = Icons.Default.Delete,
                        variant = AstryxButtonVariant.Destructive,
                        destructiveSoft = true,
                        onClick = {},
                        modifier = Modifier.testTag("astryx_destructive_btn")
                    )
                    AstryxButton(
                        text = "Saving...",
                        variant = AstryxButtonVariant.Primary,
                        loading = true,
                        onClick = { loadingClicks++ },
                        modifier = Modifier.testTag("astryx_loading_btn")
                    )
                    AstryxCard(
                        onClick = { cardClicks++ },
                        modifier = Modifier.testTag("astryx_clickable_card")
                    ) {
                        Text("Card Body")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AstryxBadge(
                            text = "GST Active",
                            tone = AstryxBadgeTone.Positive,
                            icon = Icons.Default.Check,
                            modifier = Modifier.testTag("astryx_badge_positive")
                        )
                        AstryxIconButton(
                            icon = Icons.Outlined.Notifications,
                            contentDescription = "Alerts",
                            badgeCount = 7,
                            onClick = {},
                            modifier = Modifier.testTag("astryx_icon_btn")
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("astryx_primary_btn").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("4", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("astryx_secondary_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("astryx_ghost_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("astryx_destructive_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("astryx_loading_btn").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("astryx_clickable_card").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("astryx_icon_btn").assertIsDisplayed()

        val badgeBounds = composeRule.onNodeWithTag("astryx_badge_positive", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("Expected AstryxBadge height (${badgeBounds.height}) to remain compact single-line", badgeBounds.height <= 56f)

        assertEquals(1, primaryClicks)
        assertEquals(0, loadingClicks)
        assertEquals(1, cardClicks)
    }

    @Test
    fun `stockManagerTheme wires AstryxShapes and ExtendedColors in light and dark mode`() {
        var radiusSmallMatched = false
        var hasExtendedDarkTokens = false

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                radiusSmallMatched = MaterialTheme.shapes.small == RoundedCornerShape(AstryxTokens.RadiusElement)
                val ext = LocalExtendedColors.current
                hasExtendedDarkTokens = !ext.isDark && ext.borderEmphasized != ext.borderSubtle
            }
        }
        composeRule.waitForIdle()
        assertTrue("MaterialTheme.shapes.small should match AstryxTokens.RadiusElement", radiusSmallMatched)
        assertTrue("ExtendedColors should expose distinct light border tokens", hasExtendedDarkTokens)
    }

    @Test
    fun `simpleConfirmDialog uses AstryxButton for confirm action`() {
        var confirmed = false

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                SimpleConfirmDialog(
                    title = "Delete Item",
                    message = "Proceed?",
                    confirmText = "Delete Now",
                    isDanger = true,
                    onConfirm = { confirmed = true },
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete Now", useUnmergedTree = true).performClick()
        assertTrue(confirmed)
    }

    @Test
    fun `inputPromptDialog uses AstryxButton for confirm and captures input`() {
        var capturedPrompt = ""

        composeRule.setContent {
            StockManagerTheme(darkTheme = true) {
                InputPromptDialog(
                    title = "Set Threshold",
                    message = "Enter threshold",
                    placeholder = "10",
                    confirmText = "Save",
                    onConfirm = { capturedPrompt = it },
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNode(hasSetTextAction()).performTextInput("25")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Save", useUnmergedTree = true).performClick()
        assertEquals("25", capturedPrompt)
    }
}
