package app.xiaotongzhi

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.xiaotongzhi.ui.AppTheme
import app.xiaotongzhi.ui.Root
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private var open by mutableStateOf<String?>(null)
    private var settings by mutableStateOf(false)

    override fun onCreate(b: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(b)
        if (b == null) read(intent)
        setContent { AppTheme { Root(open, { open = null }, settings, { settings = false }) } }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); read(i) }

    private fun read(i: Intent) {
        i.getStringExtra("notice")?.let { open = it; Store.op("read", it) }
        if (i.hasCategory("android.intent.category.NOTIFICATION_PREFERENCES")) settings = true
    }

    override fun onResume() {
        super.onResume()
        thread { Store.fireDue(); Alarms.schedule(this); runCatching { Store.sync() } }
    }
}
