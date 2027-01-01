package com.listen.samebeat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listen.samebeat.ui.theme.SameBeatColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthModalSheet(
    isAnonymousGuest: Boolean,
    defaultDisplayName: String,
    isLoading: Boolean,
    errorMessage: String?,
    infoMessage: String?,
    onDismiss: () -> Unit,
    onSignInEmail: (String, String) -> Unit,
    onCreateAccountEmail: (String, String, String) -> Unit,
    onForgotPassword: (String) -> Unit,
    onContinueWithGoogle: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember(defaultDisplayName) { mutableStateOf(defaultDisplayName) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = com.listen.samebeat.ui.components.SameBeatTabletLayout.MODAL_SHEET_MAX_WIDTH_DP.dp,
        containerColor = SameBeatColors.SheetSurface,
        contentColor = SameBeatColors.PrimaryText
    ) {
        com.listen.samebeat.ui.components.ForceDarkDialogSystemBars()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 22.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (selectedTab == 0) "Welcome back" else "Create your SameBeat account",
                color = SameBeatColors.PrimaryText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )

            if (isAnonymousGuest) {
                Text(
                    text = "Upgrading your guest session preserves your display name and room history.",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 12.5.sp
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.ElevatedSurface)
                    .border(1.dp, SameBeatColors.BorderSubtle, RoundedCornerShape(999.dp))
                    .padding(4.dp)
            ) {
                AuthTabButton(
                    label = "Sign in",
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f)
                )
                AuthTabButton(
                    label = "Create account",
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.weight(1f)
                )
            }

            if (selectedTab == 1) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Display name") },
                    singleLine = true,
                    colors = authTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Email") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                colors = authTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                colors = authTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (selectedTab == 0) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    TextButton(
                        onClick = { onForgotPassword(email) },
                        enabled = !isLoading
                    ) {
                        Text(
                            text = "Forgot password?",
                            color = SameBeatColors.AuroraCyan,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SameBeatColors.DangerCoral.copy(alpha = 0.16f))
                        .border(1.dp, SameBeatColors.DangerCoral.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = errorMessage,
                        color = SameBeatColors.PrimaryText,
                        fontSize = 12.5.sp
                    )
                }
            }
            if (!infoMessage.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SameBeatColors.AuroraEmerald.copy(alpha = 0.16f))
                        .border(1.dp, SameBeatColors.AuroraEmerald.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = infoMessage,
                        color = SameBeatColors.PrimaryText,
                        fontSize = 12.5.sp
                    )
                }
            }

            Button(
                onClick = {
                    if (selectedTab == 0) onSignInEmail(email, password)
                    else onCreateAccountEmail(email, password, displayName)
                },
                enabled = !isLoading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SameBeatColors.AuroraCyan,
                    contentColor = SameBeatColors.Background
                ),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = SameBeatColors.Background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                } else {
                    Text(
                        text = if (selectedTab == 0) "Sign in" else "Create account",
                        color = SameBeatColors.Background,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HorizontalDivider(modifier = Modifier.weight(1f), color = SameBeatColors.BorderSubtle)
                Text("or", color = SameBeatColors.SecondaryText, fontSize = 12.sp)
                HorizontalDivider(modifier = Modifier.weight(1f), color = SameBeatColors.BorderSubtle)
            }

            OutlinedButton(
                onClick = onContinueWithGoogle,
                enabled = !isLoading,
                shape = RoundedCornerShape(999.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, SameBeatColors.BorderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = "Continue with Google",
                    color = SameBeatColors.PrimaryText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.5.sp,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}

@Composable
private fun AuthTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) SameBeatColors.SurfaceCard else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) SameBeatColors.AuroraCyan else SameBeatColors.SecondaryText,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 13.5.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun authTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = SameBeatColors.AuroraCyan,
    unfocusedBorderColor = SameBeatColors.BorderSubtle,
    focusedLabelColor = SameBeatColors.AuroraCyan,
    unfocusedLabelColor = SameBeatColors.SecondaryText,
    focusedTextColor = SameBeatColors.PrimaryText,
    unfocusedTextColor = SameBeatColors.PrimaryText,
    cursorColor = SameBeatColors.AuroraCyan
)
