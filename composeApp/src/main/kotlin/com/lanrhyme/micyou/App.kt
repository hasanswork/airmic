/*
 * MicYou — Turns your Android device into a high-quality PC microphone.
 * Copyright (C) 2026 LanRhyme <https://github.com/MicYou-Dev/MicYou>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version, with the MicYou Plugin Exception.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 */

package com.lanrhyme.micyou

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import com.lanrhyme.micyou.network.ConnectionErrorDetails
import com.lanrhyme.micyou.theme.AppTheme
import com.lanrhyme.micyou.theme.ThemeMode
import com.lanrhyme.micyou.ui.dialog.PermissionDialog
import com.lanrhyme.micyou.ui.AirMicHome
import com.lanrhyme.micyou.ui.AirMicTheme
import com.lanrhyme.micyou.update.UpdateInfo
import com.lanrhyme.micyou.util.currentTimeSeconds
import com.lanrhyme.micyou.util.formatBytes
import com.lanrhyme.micyou.util.setAppLocale
import com.lanrhyme.micyou.viewmodel.UpdateDownloadState
import com.lanrhyme.micyou.util.openUrl
import com.lanrhyme.micyou.util.PermissionState
import com.lanrhyme.micyou.viewmodel.MainViewModel
import androidx.activity.ComponentActivity

@Composable
fun App(
    viewModel: MainViewModel? = null,
    activity: ComponentActivity? = null,
    // Permission dialog parameters (Android)
    showPermissionDialog: Boolean = false,
    currentPermissions: List<PermissionState> = emptyList(),
    onRequestPermissions: (List<String>) -> Unit = {},
    onPermissionDialogDismiss: () -> Unit = {},
    // Flag to indicate permission dialog has been dismissed (to control first launch dialog timing)
    isPermissionDialogDismissed: Boolean = true
) {
    val finalViewModel = viewModel ?: viewModel { MainViewModel() }
    val uiState by finalViewModel.uiState.collectAsState()
    val languageCode = uiState.language.code

    // Track initial language to avoid unnecessary recreate on first composition
    val initialLanguageCode = remember { languageCode }
    LaunchedEffect(languageCode) {
        if (languageCode != initialLanguageCode) {
            setAppLocale(languageCode)
            activity?.recreate()
        }
    }

    key(languageCode) {
        // AirMic: one fixed look that follows the phone's light or dark setting.
        AppTheme(
            themeMode = ThemeMode.System,
            seedColor = androidx.compose.ui.graphics.Color(0xFF4F6EF7),
            useDynamicColor = false,
            oledPureBlack = false,
            paletteStyle = uiState.paletteStyle,
            useExpressiveShapes = uiState.useExpressiveShapes
        ) {
            AirMicTheme {
                AirMicHome(finalViewModel)

                // Permission Dialog (Android)
                if (showPermissionDialog && currentPermissions.isNotEmpty()) {
                    PermissionDialog(
                        activity = activity,
                        permissions = currentPermissions,
                        onDismiss = onPermissionDialogDismiss,
                        onRequestPermissions = onRequestPermissions
                    )
                }

                // Connection Error Dialog
                val errorDetailsValue = uiState.errorDetails
                if (uiState.showErrorDialog && errorDetailsValue != null) {
                    ConnectionErrorDialog(
                        errorDetails = errorDetailsValue,
                        onDismiss = { finalViewModel.dismissErrorDialog() },
                        onRetry = { finalViewModel.retryAfterError() }
                    )
                }
            }
        }
    }
}

/**
 * 连接错误对话框组件
 */
@Composable
private fun ConnectionErrorDialog(
    errorDetails: ConnectionErrorDetails,
    onDismiss: () -> Unit,
    onRetry: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = errorDetails.localizedTitle,
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = errorDetails.localizedMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (errorDetails.recoverySuggestions.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.errorSuggestionsTitle),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    errorDetails.recoverySuggestions.forEach { suggestion ->
                        Text(
                            text = "• $suggestion",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.errorDialogRetry))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.errorDialogDismiss))
            }
        }
    )
}