package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.auth.AuthManager
import com.example.ui.StockViewModel
import com.example.ui.components.AstryxButton
import com.example.ui.components.AstryxButtonSize
import com.example.ui.components.AstryxButtonVariant
import com.example.ui.components.AstryxCard
import com.example.ui.theme.AstryxTokens
import com.example.ui.theme.LocalExtendedColors

enum class TeamGateMode { CREATE_TEAM, JOIN_TEAM }

@Composable
fun TeamGateScreen(viewModel: StockViewModel) {
    val ext = LocalExtendedColors.current
    val currentUserEmail by viewModel.currentUserEmail.collectAsState()
    val pendingJoinCode by viewModel.pendingJoinCode.collectAsState()
    val teamLoading by viewModel.teamLoading.collectAsState()
    val teamSyncError by viewModel.teamSyncError.collectAsState()

    var mode by remember {
        mutableStateOf(
            if (!pendingJoinCode.isNullOrBlank()) TeamGateMode.JOIN_TEAM else TeamGateMode.CREATE_TEAM
        )
    }
    var teamName by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf(pendingJoinCode.orEmpty()) }
    var errorMessage by remember { mutableStateOf("") }

    LaunchedEffect(pendingJoinCode) {
        val code = pendingJoinCode?.trim().orEmpty()
        if (code.isNotBlank()) {
            inviteCode = code
            mode = TeamGateMode.JOIN_TEAM
            errorMessage = ""
        }
    }

    fun submitCreateTeam() {
        val clean = teamName.trim()
        if (clean.length < 2) {
            errorMessage = "Enter a shop / team name (at least 2 characters)."
            return
        }
        errorMessage = ""
        viewModel.createTeam(clean) { ok, msg ->
            if (!ok) {
                errorMessage = msg ?: "Could not create workspace."
            }
        }
    }

    fun submitJoinTeam() {
        val norm = AuthManager.normalizeInviteCode(inviteCode)
        if (norm.length < 4) {
            errorMessage = "Enter a valid invite code (e.g. HS-A1B2C3)."
            return
        }
        errorMessage = ""
        viewModel.joinTeam(inviteCode) { ok, msg ->
            if (!ok) {
                errorMessage = msg ?: "Could not join team with that invite code."
            }
        }
    }

    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primary.copy(alpha = if (ext.isDark) 0.14f else 0.08f),
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.background
        )
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        AstryxCard(
            shape = RoundedCornerShape(AstryxTokens.RadiusPage),
            containerColor = ext.surfaceElevated,
            borderColor = ext.borderEmphasized,
            contentPadding = PaddingValues(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp)
                .testTag("team_gate_card")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top Signed-In Identity + Sign Out Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Text(
                            text = currentUserEmail ?: "Signed in",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    AstryxButton(
                        text = "Sign Out",
                        leadingIcon = Icons.AutoMirrored.Filled.Logout,
                        variant = AstryxButtonVariant.Ghost,
                        size = AstryxButtonSize.Sm,
                        onClick = { viewModel.authManager.logout() },
                        modifier = Modifier.testTag("team_gate_signout_button")
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                AnimatedVisibility(visible = !teamSyncError.isNullOrBlank()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ext.warning.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, ext.warning.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("team_sync_error_banner")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = teamSyncError.orEmpty(),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Medium
                                )
                                AstryxButton(
                                    text = if (teamLoading) "Syncing…" else "Retry Sync Existing Team",
                                    variant = AstryxButtonVariant.Secondary,
                                    size = AstryxButtonSize.Sm,
                                    enabled = !teamLoading,
                                    onClick = { viewModel.retrySyncTeams() },
                                    modifier = Modifier.testTag("team_retry_sync_button")
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }

                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (mode == TeamGateMode.CREATE_TEAM) Icons.Default.AddBusiness else Icons.Default.Groups,
                        contentDescription = "Team Setup",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = if (mode == TeamGateMode.CREATE_TEAM) "Create Your Shop Team" else "Join an Existing Team",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = if (mode == TeamGateMode.CREATE_TEAM) {
                        "Start with a fresh empty inventory, billing ledger, and store profile for your shop."
                    } else {
                        "Enter the invite code or open an invite link from your shop administrator."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Mode Switcher Tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TeamModeTabButton(
                        text = "Create Team",
                        selected = mode == TeamGateMode.CREATE_TEAM,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("team_tab_create")
                    ) {
                        mode = TeamGateMode.CREATE_TEAM
                        errorMessage = ""
                    }
                    TeamModeTabButton(
                        text = "Join Team",
                        selected = mode == TeamGateMode.JOIN_TEAM,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("team_tab_join")
                    ) {
                        mode = TeamGateMode.JOIN_TEAM
                        errorMessage = ""
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                if (mode == TeamGateMode.CREATE_TEAM) {
                    OutlinedTextField(
                        value = teamName,
                        onValueChange = { teamName = it; errorMessage = "" },
                        label = { Text("Shop / Workspace Name") },
                        placeholder = { Text("e.g. Shree Ambika Hardware") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Storefront,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        singleLine = true,
                        enabled = !teamLoading,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitCreateTeam() }),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("team_name_input")
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "You will become the workspace Admin and receive a shareable invite code (e.g. HS-XXXXXX) for your staff.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    AstryxButton(
                        text = if (teamLoading) "Creating Workspace…" else "Create Fresh Workspace",
                        variant = AstryxButtonVariant.Primary,
                        size = AstryxButtonSize.Lg,
                        enabled = !teamLoading,
                        onClick = { submitCreateTeam() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("team_create_button")
                    )
                } else {
                    OutlinedTextField(
                        value = inviteCode,
                        onValueChange = { inviteCode = it.uppercase(); errorMessage = "" },
                        label = { Text("Team Invite Code") },
                        placeholder = { Text("e.g. HS-A1B2C3") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        singleLine = true,
                        enabled = !teamLoading,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitJoinTeam() }),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("team_invite_code_input")
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    AstryxButton(
                        text = "Use Legacy Store Code (HS-LEGACY)",
                        leadingIcon = Icons.Default.Key,
                        variant = AstryxButtonVariant.Secondary,
                        size = AstryxButtonSize.Sm,
                        enabled = !teamLoading,
                        onClick = {
                            inviteCode = "HS-LEGACY"
                            errorMessage = ""
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("team_use_legacy_code_button")
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Joining a team connects you only to that shop's inventory, invoices, and khata records. Pre-migration Hardware Depot stores use HS-LEGACY.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    AstryxButton(
                        text = if (teamLoading) "Joining Team…" else "Join Team Workspace",
                        variant = AstryxButtonVariant.Primary,
                        size = AstryxButtonSize.Lg,
                        enabled = !teamLoading,
                        onClick = { submitJoinTeam() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("team_join_button")
                    )
                }

                if (teamLoading) {
                    Spacer(modifier = Modifier.height(12.dp))
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }

                AnimatedVisibility(visible = errorMessage.isNotBlank()) {
                    Column {
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = ext.danger.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, ext.danger.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("team_gate_error_banner")
                        ) {
                            Text(
                                text = errorMessage,
                                color = ext.danger,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TeamModeTabButton(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        tonalElevation = if (selected) 1.dp else 0.dp,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
