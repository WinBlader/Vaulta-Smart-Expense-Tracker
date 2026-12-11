package com.waleed.vaulta.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider
import com.waleed.vaulta.android.data.repository.AuthRepository
import com.waleed.vaulta.android.ui.theme.ExpenseTrackerAndroidTheme
import dagger.hilt.android.AndroidEntryPoint
import io.github.jan.supabase.auth.handleDeeplinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var expenseRepository: com.waleed.vaulta.android.data.repository.ExpenseRepository

    private var lastResumeSyncAt: Long = 0L
    private val pendingWidgetActionState = mutableStateOf<String?>(null)

    private fun extractWidgetAction(intent: Intent?): String? {
        return intent?.getStringExtra(
            com.waleed.vaulta.android.appwidget.VaultaHomeWidgetProvider.EXTRA_WIDGET_ACTION
        )?.takeIf { it.isNotBlank() }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Permission result handled
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        // Wire deep links for OAuth and Magic Link callbacks
        try {
            SupabaseClientProvider.client.handleDeeplinks(intent)
        } catch (_: Exception) {}
        pendingWidgetActionState.value = extractWidgetAction(intent)

        // Trigger cloud sync, reinstall restoration, and Realtime subscription on launch if authenticated
        if (authRepository.isLoggedIn()) {
            lastResumeSyncAt = System.currentTimeMillis()
            expenseRepository.startRealtimeLedgerSync()
            CoroutineScope(Dispatchers.IO).launch {
                expenseRepository.syncUserTransactions()
            }
        }

        // Foreground 8-second polling fallback while resumed for GPay-speed cross-device convergence
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(8_000L)
                    if (authRepository.isLoggedIn()) {
                        expenseRepository.startRealtimeLedgerSync()
                        withContext(Dispatchers.IO) {
                            expenseRepository.syncLedgerDelta()
                        }
                    }
                }
            }
        }

        // Request POST_NOTIFICATIONS permission for Android 13+ (API 33+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            val themeMode by authRepository.themeMode.collectAsStateWithLifecycle()
            val isDark = when (themeMode) {
                "DARK" -> true
                "LIGHT" -> false
                else -> isSystemInDarkTheme()
            }
            DisposableEffect(isDark) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
                onDispose {}
            }
            ExpenseTrackerAndroidTheme(darkTheme = isDark) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    NavHostScreen(
                        isLoggedIn = authRepository.isLoggedIn(),
                        isPrivacyPolicyAccepted = authRepository.isPrivacyPolicyAccepted(),
                        pendingWidgetAction = pendingWidgetActionState.value,
                        onWidgetActionConsumed = { pendingWidgetActionState.value = null }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val now = System.currentTimeMillis()
        if (authRepository.isLoggedIn() && (now - lastResumeSyncAt) > 1_500L) {
            lastResumeSyncAt = now
            expenseRepository.startRealtimeLedgerSync()
            CoroutineScope(Dispatchers.IO).launch {
                expenseRepository.syncLedgerDelta()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        try {
            SupabaseClientProvider.client.handleDeeplinks(intent)
        } catch (_: Exception) {}
        extractWidgetAction(intent)?.let { action ->
            pendingWidgetActionState.value = action
        }
    }
}
