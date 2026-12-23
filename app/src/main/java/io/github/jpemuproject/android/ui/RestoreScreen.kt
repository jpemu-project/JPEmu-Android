// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.ui

import android.app.ActivityManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jpemuproject.android.R
import io.github.jpemuproject.android.data.Prefs
import io.github.jpemuproject.android.data.SafDir
import io.github.jpemuproject.android.data.SaveRestore
import io.github.jpemuproject.android.data.SaveStore
import io.github.jpemuproject.android.look.Face
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ゲームの画面（別のプロセス）が、まだセーブを書いているかもしれないか */
private fun playing(ctx: Context) = (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
    .runningAppProcesses.orEmpty().any { it.processName == ctx.packageName + ":game" }

/** 残してあるセーブを選んで、いまのセーブと入れ替える画面 */
@Composable
internal fun RestoreScreen(prefs: Prefs, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(SaveRestore.list(ctx.filesDir)) }
    var ask by remember { mutableStateOf<SaveRestore.Item?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Int?>(null) }
    BackHandler(enabled = busy) { }

    RestoreContent(list, onPick = { ask = it }, onBack = { if (!busy) onBack() })

    ask?.let { item ->
        AlertDialog(
            onDismissRequest = { ask = null },
            containerColor = Win.Base, shape = Win.shape(26.dp),
            title = { Text(stringResource(R.string.restore)) },
            text = { Text(stringResource(R.string.restore_confirm, item.title, dateText(item.time))) },
            confirmButton = {
                TextButton(onClick = {
                    ask = null
                    busy = true
                    scope.launch {
                        result = withContext(Dispatchers.IO + NonCancellable) {
                            try {
                                var n = 0
                                while (playing(ctx)) { if (++n > 60) throw IllegalStateException("playing"); delay(500) }
                                val tree = prefs.saveTree
                                val sent = SaveRestore.restore(ctx.filesDir, item, tree?.let { SafDir(ctx, it, SaveStore.dirName(ctx, item.sys)) }, tree.toString())
                                if (sent) R.string.restore_done else R.string.restore_later
                            } catch (e: Exception) {
                                android.util.Log.w("JPEmu", "cannot restore", e)
                                R.string.restore_failed
                            }
                        }
                        list = SaveRestore.list(ctx.filesDir)
                        busy = false
                    }
                }) { Text(stringResource(R.string.restore_do)) }
            },
            dismissButton = { TextButton(onClick = { ask = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (busy) AlertDialog(
        onDismissRequest = {},
        containerColor = Win.Base, shape = Win.shape(26.dp),
        title = { Text(stringResource(R.string.restore)) },
        text = { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Win.Accent) },
        confirmButton = {},
    )
    result?.let { msg ->
        AlertDialog(
            onDismissRequest = { result = null },
            containerColor = Win.Base, shape = Win.shape(26.dp),
            text = { Text(stringResource(msg)) },
            confirmButton = { TextButton(onClick = { result = null }) { Text(stringResource(R.string.ok)) } },
        )
    }
}

@Composable
private fun dateText(time: Long): String {
    val locale = LocalContext.current.resources.configuration.locales[0]
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(time))
}

@Composable
internal fun RestoreContent(list: List<SaveRestore.Item>, onPick: (SaveRestore.Item) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().screenBackground().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Win.Text) }
            Spacer(Modifier.width(14.dp))
            Text(stringResource(R.string.restore), color = Win.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text(stringResource(R.string.restore_help), color = Win.Text, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 14.dp))
        Column(Modifier.fillMaxWidth().weight(1f).padding(bottom = 16.dp).face(24.dp, Face.LIST).padding(vertical = 10.dp)) {
            if (list.isEmpty()) Text(stringResource(R.string.restore_none), color = Win.ListText, modifier = Modifier.padding(20.dp))
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 2.dp)) {
                items(list, key = { it.key }) { item ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(item) }.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Orb(item.sys, 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.title, color = Win.ListText, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(item.sys.nameRes) + " · " + dateText(item.time), color = Win.ListSub, fontSize = 13.sp)
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Win.Line)
                }
            }
        }
    }
}
