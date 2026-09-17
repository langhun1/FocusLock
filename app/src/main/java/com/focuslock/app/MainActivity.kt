package com.focuslock.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.focuslock.app.admin.KioskManager
import com.focuslock.app.focus.FocusActivity
import com.focuslock.app.ui.BackupScreen
import com.focuslock.app.ui.DoneDialog
import com.focuslock.app.ui.FocusLockTheme
import com.focuslock.app.ui.SetupScreen
import com.focuslock.app.ui.StatsScreen
import com.focuslock.app.ui.WhitelistScreen

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_SHOW_DONE = "extra_show_done"
        const val EXTRA_DONE_MINUTES = "extra_done_minutes"
    }

    private val doneEvent = mutableStateOf<Pair<Boolean, Long>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 已配成 Device Owner 时，每次进入界面都重新落实强锁策略（幂等，防被绕过）
        KioskManager.applyDeviceOwnerPolicies(this)

        // 专注进行中：若从桌面进入，直接带用户回到专注页
        val wantsDone = intent?.getBooleanExtra(EXTRA_SHOW_DONE, false) == true
        if (FocusSession.isActive(this) && !wantsDone) {
            startActivity(Intent(this, FocusActivity::class.java))
            finish()
            return
        }
        if (wantsDone) {
            doneEvent.value = true to intent.getLongExtra(EXTRA_DONE_MINUTES, 0L)
        }

        setContent {
            FocusLockTheme {
                MainRoute(
                    showDone = doneEvent.value,
                    onDoneDismissed = { doneEvent.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_DONE, false)) {
            doneEvent.value = true to intent.getLongExtra(EXTRA_DONE_MINUTES, 0L)
        } else if (FocusSession.isActive(this)) {
            startActivity(Intent(this, FocusActivity::class.java))
            finish()
        }
    }
}

@Composable
private fun MainRoute(
    showDone: Pair<Boolean, Long>?,
    onDoneDismissed: () -> Unit,
) {
    var screen by remember { mutableStateOf("setup") }   // setup | whitelist | stats | backup
    when (screen) {
        "whitelist" -> WhitelistScreen(onBack = { screen = "setup" })
        "stats" -> StatsScreen(onBack = { screen = "setup" })
        "backup" -> BackupScreen(onBack = { screen = "setup" })
        else -> SetupScreen(
            onOpenWhitelist = { screen = "whitelist" },
            onOpenStats = { screen = "stats" },
            onOpenBackup = { screen = "backup" },
        )
    }

    if (showDone?.first == true) {
        DoneDialog(
            minutes = showDone.second,
            onDismiss = onDoneDismissed,
        )
    }
}
