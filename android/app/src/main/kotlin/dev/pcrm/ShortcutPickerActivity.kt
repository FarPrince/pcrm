package dev.pcrm

import android.content.Intent
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.pcrm.notif.Shortcuts
import dev.pcrm.ui.PcrmTheme

/**
 * "PCRM page" in the home screen's list of widgets and shortcuts: pick a page and it becomes an icon
 * of its own, which can go in a folder like any other app.
 */
class ShortcutPickerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setResult(RESULT_CANCELED)
        val sm = getSystemService(ShortcutManager::class.java)
        if (intent.action != Intent.ACTION_CREATE_SHORTCUT || sm == null) {
            finish()
            return
        }
        val icons = Shortcuts.Page.entries.associateWith { Shortcuts.pageBitmap(this, it) }
        setContent {
            PcrmTheme {
                Scaffold { pad ->
                    Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
                        Text(
                            "Open which page?",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        )
                        for (page in Shortcuts.Page.entries) {
                            ListItem(
                                headlineContent = { Text(page.label) },
                                leadingContent = {
                                    Image(
                                        remember(page) { icons.getValue(page).asImageBitmap() },
                                        contentDescription = null,
                                        modifier = Modifier.size(40.dp).clip(CircleShape),
                                    )
                                },
                                modifier = Modifier.clickable {
                                    setResult(RESULT_OK, sm.createShortcutResultIntent(Shortcuts.page(this@ShortcutPickerActivity, page, icons.getValue(page))))
                                    finish()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
