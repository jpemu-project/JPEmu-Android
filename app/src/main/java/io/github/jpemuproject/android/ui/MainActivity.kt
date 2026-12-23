// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jpemuproject.android.data.Systems
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.SwitchDefaults
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import io.github.jpemuproject.android.BuildConfig
import io.github.jpemuproject.android.R
import io.github.jpemuproject.android.data.BiosStore
import io.github.jpemuproject.android.data.CoreManager
import io.github.jpemuproject.android.data.Game
import io.github.jpemuproject.android.data.GameSystem
import io.github.jpemuproject.android.data.Library
import io.github.jpemuproject.android.data.Prefs
import io.github.jpemuproject.android.data.RomFile
import io.github.jpemuproject.android.data.RomScanner
import io.github.jpemuproject.android.data.SystemFolder
import io.github.jpemuproject.android.data.Thumbnails
import io.github.jpemuproject.android.data.UpdateChecker
import io.github.jpemuproject.android.look.Face
import io.github.jpemuproject.android.look.Lang
import io.github.jpemuproject.android.look.Skin
import io.github.jpemuproject.android.look.Skins
import io.github.jpemuproject.android.play.GameActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 画面は「状態を持つ部分（〜Screen）」と「受け取ったものを描くだけの部分（〜Content）」に分けてある。
// 〜Content は見本のデータで画面写真を撮るのにも使う（src/test の ScreenshotTest）。
// 見た目は Windows 版（JPEmu Renamer のライト）にそろえる。色や部品は WinLook.kt にある。

/** 画面の種類 */
private sealed interface Screen {
    data object Home : Screen
    data class Games(val folder: SystemFolder) : Screen
    data object Settings : Screen
    data object Restore : Screen
}

/** 画像を取ってくるのは同時に4つまで */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val thumbDispatcher = Dispatchers.IO.limitedParallelism(4)

/** Material の部品（窓やスイッチ）の色を、いまのスキンに合わせる */
@Composable
internal fun JPEmuTheme(content: @Composable () -> Unit) {
    val scheme = if (Win.skin.dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = scheme.copy(
            primary = Win.Accent, onPrimary = Win.OnAccent,
            background = Win.Base, surface = Win.Base, surfaceContainerHigh = Win.Base,
            onBackground = Win.Text, onSurface = Win.Text, onSurfaceVariant = Win.Text,
        ),
        content = content,
    )
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 音が鳴っていない間も、音量ボタンで（着信音ではなく）ゲームの音量を変えられるように
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        // 0.2.3 までの「エラーの記録」のファイルを片付ける
        for (f in listOf("last-error.txt", "playing.txt")) java.io.File(filesDir, f).delete()
        enableEdgeToEdge()
        val prefs = Prefs(this)
        Win.skin = Skins.byId(prefs.skin)
        setContent {
            // ステータスバーの文字の色を、スキンの地の明るさに合わせる
            val dark = Win.skin.dark
            LaunchedEffect(dark) {
                val bar = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0x66000000)
                enableEdgeToEdge(bar, bar)
            }
            JPEmuTheme { App(prefs) }
        }
    }
}

// 画面の種類を文字で覚えておく（言語を変えたときなど、画面を作り直しても同じ画面に戻る）
private fun Screen.key(): String = when (this) {
    Screen.Home -> "home"
    Screen.Settings -> "settings"
    Screen.Restore -> "restore"
    is Screen.Games -> "games:${folder.sys.id}"
}

private fun screenOf(prefs: Prefs, key: String): Screen = when {
    key == "settings" -> Screen.Settings
    key == "restore" -> Screen.Restore
    key.startsWith("games:") -> {
        val sys = Systems.byId(key.removePrefix("games:"))
        val tree = sys?.let { prefs.folderOf(it.id) }
        if (sys != null && tree != null) Screen.Games(SystemFolder(sys, tree)) else Screen.Home
    }
    else -> Screen.Home
}

@Composable
private fun App(prefs: Prefs) {
    var key by rememberSaveable { mutableStateOf("home") }
    val go = { s: Screen -> key = s.key() }
    val screen = remember(key) { screenOf(prefs, key) }
    BackHandler(enabled = screen != Screen.Home) { go(if (screen == Screen.Restore) Screen.Settings else Screen.Home) }
    when (screen) {
        Screen.Home -> HomeScreen(prefs, onOpen = { go(Screen.Games(it)) }, onSettings = { go(Screen.Settings) })
        is Screen.Games -> GamesScreen(prefs, screen.folder, onBack = { go(Screen.Home) })
        Screen.Settings -> SettingsScreen(prefs, onRestore = { go(Screen.Restore) }, onBack = { go(Screen.Home) })
        Screen.Restore -> RestoreScreen(prefs, onBack = { go(Screen.Settings) })
    }
}

/** フォルダを選んでもらい、ずっと読めるように許可を保存する */
@Composable
private fun rememberFolderPicker(write: Boolean = false, onPicked: (Uri) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            ctx.contentResolver.takePersistableUriPermission(uri, flags)
            onPicked(uri)
        }
    }
    return { launcher.launch(null) }
}

/** BIOS のファイルを選んでもらい、アプリの中に写す。違うファイルなら知らせる。返す関数に機種を渡すと、選ぶ画面が開く */
@Composable
private fun rememberBiosPicker(onReady: (GameSystem) -> Unit): (GameSystem) -> Unit {
    val ctx = LocalContext.current
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var wrong by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val sys = target?.let(Systems::byId)
        val bios = sys?.bios
        if (uri != null && bios != null) { if (BiosStore.import(ctx, uri, bios)) onReady(sys) else wrong = bios.file }
    }
    wrong?.let { file ->
        AlertDialog(
            onDismissRequest = { wrong = null },
            containerColor = Win.Base, shape = Win.shape(26.dp),
            text = { Text(stringResource(R.string.bios_wrong, file)) },
            confirmButton = { TextButton(onClick = { wrong = null }) { Text(stringResource(R.string.ok)) } },
        )
    }
    return { sys -> target = sys.id; launcher.launch(arrayOf("*/*")) }
}

private fun countText(n: Int) = "%,d".format(n)

// ---------- 機種の一覧 ----------

@Composable
private fun HomeScreen(prefs: Prefs, onOpen: (SystemFolder) -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    var folders by remember { mutableStateOf(prefs.folders()) }
    var latest by remember { mutableStateOf(prefs.latestVersion) }
    var choosing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<GameSystem?>(null) }
    var menuFor by remember { mutableStateOf<SystemFolder?>(null) }
    // 本数は一度数えたら覚えておく（一覧を開くと数え直す）
    var counts by remember { mutableStateOf(mapOf<String, Int>()) }

    val pick = rememberFolderPicker { uri ->
        picking?.let { s ->
            prefs.setFolder(s.id, uri)
            Library.invalidate(s.id)
            folders = prefs.folders()
        }
        picking = null
    }
    LaunchedEffect(folders) {
        for (f in folders) {
            val n = Library.cached(f.sys.id)?.size ?: withContext(Dispatchers.IO) { try { Library.load(ctx, f).size } catch (_: Exception) { null } }
            if (n != null) counts = counts + (f.sys.id to n)
        }
    }
    // 新しい版があるか（半日に1回だけ調べる）
    LaunchedEffect(Unit) {
        val now = System.currentTimeMillis()
        if (now - prefs.lastUpdateCheck > 12 * 3600_000L) {
            val v = withContext(Dispatchers.IO) { UpdateChecker.latest() }
            prefs.lastUpdateCheck = now
            if (v != null) { prefs.latestVersion = v; latest = v }
        }
    }

    HomeContent(
        newVersion = latest?.takeIf { UpdateChecker.isNewer(it, BuildConfig.VERSION_NAME) },
        folders = folders,
        countOf = { counts[it.sys.id] },
        onOpenSite = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.DOWNLOAD))) },
        onAdd = { choosing = true },
        onOpen = onOpen,
        onMenu = { menuFor = it },
        onSettings = onSettings,
    )

    if (choosing) {
        val added = folders.map { it.sys.id }.toSet()
        SystemChooser(Systems.all.filter { it.id !in added }, onDismiss = { choosing = false }) { s ->
            choosing = false
            picking = s
            pick()
        }
    }
    menuFor?.let { f ->
        SoftDialog(onDismiss = { menuFor = null }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Orb(f.sys, 40.dp)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(stringResource(f.sys.nameRes), color = Win.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(f.label, color = Win.Sub, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            VSpace(18)
            SoftPill(stringResource(R.string.refolder), Modifier.fillMaxWidth()) { menuFor = null; picking = f.sys; pick() }
            VSpace(12)
            SoftPill(stringResource(R.string.remove_system), Modifier.fillMaxWidth()) {
                menuFor = null
                prefs.setFolder(f.sys.id, null)
                Library.invalidate(f.sys.id)
                folders = prefs.folders()
            }
            Text(stringResource(R.string.remove_note), color = Win.Sub, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, start = 8.dp))
        }
    }
}

@Composable
internal fun HomeContent(
    newVersion: String?,
    folders: List<SystemFolder>,
    countOf: (SystemFolder) -> Int?,
    onOpenSite: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (SystemFolder) -> Unit,
    onMenu: (SystemFolder) -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize().screenBackground().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
        // 上：ロゴと設定のボタン
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(size = 40, sub = "for Android")
            Spacer(Modifier.weight(1f))
            RoundButton(onSettings) { Icon(Icons.Default.Settings, stringResource(R.string.settings), tint = Win.Text) }
        }
        if (newVersion != null) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 14.dp).face(16.dp, elevation = 4.dp).clickable(onClick = onOpenSite).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).background(Win.Red, CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.update_available, newVersion), color = Win.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.update_open_site), color = Win.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (folders.isEmpty()) {
            // 初めて開いたとき：大きなロゴと、機種を追加するボタンだけ
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(bottom = 16.dp).face(28.dp).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Logo(size = 64)
                VSpace(28)
                Text(stringResource(R.string.setup_add), color = Win.Text, fontSize = 15.sp, lineHeight = 24.sp)
                VSpace(28)
                AccentPill(stringResource(R.string.add_system), Modifier.fillMaxWidth(), onAdd)
            }
            return@Column
        }
        // 機種の一覧（Windows 版の左の欄と同じ形）。長押しでフォルダの選び直し・一覧から外す
        Column(Modifier.fillMaxWidth().weight(1f).padding(bottom = 16.dp).face(28.dp).padding(top = 14.dp, bottom = 14.dp)) {
            Text(stringResource(R.string.systems), color = Win.Sub, fontSize = 13.sp, modifier = Modifier.padding(start = 22.dp, bottom = 6.dp))
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                items(folders, key = { it.sys.id }) { f -> SystemRow(f, countOf(f), { onOpen(f) }, { onMenu(f) }) }
            }
            SoftPill(stringResource(R.string.add_system), Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 8.dp), onClick = onAdd)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SystemRow(f: SystemFolder, count: Int?, onClick: () -> Unit, onLongClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Orb(f.sys, 50.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(f.sys.nameRes), color = Win.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(
                if (count != null) stringResource(R.string.game_count, countText(count)) else f.label,
                color = Win.Sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text("›", color = Win.Sub, fontSize = 26.sp)
    }
}

/** 追加する機種を選ぶ窓 */
@Composable
internal fun SystemChooser(systems: List<GameSystem>, onDismiss: () -> Unit, onPick: (GameSystem) -> Unit) {
    SoftDialog(onDismiss) {
        Text(stringResource(R.string.choose_system), color = Win.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        VSpace(8)
        if (systems.isEmpty()) Text(stringResource(R.string.all_added), color = Win.Sub)
        LazyColumn(Modifier.heightIn(max = 460.dp)) {
            items(systems, key = { it.id }) { s ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onPick(s) }.padding(vertical = 4.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Orb(s, 40.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(s.nameRes), color = Win.Text, fontSize = 16.sp)
                }
            }
        }
    }
}

// ---------- ゲームの一覧 ----------

@Composable
private fun GamesScreen(prefs: Prefs, folder: SystemFolder, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val sys = folder.sys
    val scope = rememberCoroutineScope()
    var games by remember { mutableStateOf(Library.cached(sys.id)) }
    var failed by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var boxart by remember { mutableStateOf(prefs.showBoxart) }
    var askCore by remember { mutableStateOf<Game?>(null) }
    var askBios by remember { mutableStateOf<Game?>(null) }
    var biosGame by remember { mutableStateOf<Game?>(null) }     // BIOS を選んだあとに始めるゲーム
    var downloading by remember { mutableStateOf<Float?>(null) }
    var downloadFailed by remember { mutableStateOf(false) }
    // パッケージ画像の「まとめてダウンロード」：進み具合（済んだ本数, 全体の本数。全体が 0 のあいだは準備中）と結果
    var bulk by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val bulkStop = remember { AtomicBoolean(false) }
    var bulkResult by remember { mutableStateOf<String?>(null) }
    var artVersion by remember { mutableIntStateOf(0) }

    fun startBulk() {
        val list = games ?: return
        bulk = 0 to 0
        bulkStop.set(false)
        scope.launch {
            val saved = AtomicInteger()
            val noName = AtomicInteger()        // ROM が名前の一覧に無い
            val noImage = AtomicInteger()       // 画像集に画像が無い
            val failed = AtomicInteger()        // 通信や読み取りに失敗したもの（「画像が無い」とは分けて数える）
            val inRow = AtomicInteger()         // 続けて失敗した本数。多ければネットが切れたとみて止める
            val error = AtomicBoolean(false)
            withContext(Dispatchers.IO) {
                if (!Thumbnails.prepare(ctx, sys)) { error.set(true); return@withContext }
                bulk = 0 to list.size
                val done = AtomicInteger()
                // 6本まで同時に取ってくる（空いたところから次へ進む）。「やめる」か、ネットが切れたときに止める
                val next = AtomicInteger()
                List(6) {
                    async {
                        while (!bulkStop.get() && !error.get()) {
                            val g = list.getOrNull(next.getAndIncrement()) ?: break
                            val rom = try { Library.crcOf(ctx, folder, g.file) } catch (_: Exception) { null }
                            fun get(r: RomFile) = try { Thumbnails.download(ctx, sys, r) } catch (_: Exception) { Thumbnails.Got.ERROR }
                            var got = rom?.let { get(it) }
                            // 保存してある CRC が違っているのかもしれないので、ROM を読み直して確かめる
                            if (got == Thumbnails.Got.NO_NAME) {
                                val again = try { Library.crcOf(ctx, folder, g.file, fresh = true) } catch (_: Exception) { null }
                                got = if (again == null) null else if (again.crc == rom?.crc && again.crcNoHeader == rom.crcNoHeader) got else get(again)
                            }
                            when (got) {
                                Thumbnails.Got.SAVED -> { saved.incrementAndGet(); inRow.set(0) }
                                Thumbnails.Got.NO_NAME -> { noName.incrementAndGet(); inRow.set(0) }
                                Thumbnails.Got.NO_IMAGE -> { noImage.incrementAndGet(); inRow.set(0) }
                                Thumbnails.Got.ERROR -> { failed.incrementAndGet(); if (inRow.incrementAndGet() >= 8) error.set(true) }
                                null -> failed.incrementAndGet()
                            }
                            bulk = done.incrementAndGet() to list.size
                        }
                    }
                }.awaitAll()
            }
            bulk = null
            artVersion++
            bulkResult = if (error.get()) ctx.getString(R.string.boxart_bulk_failed, saved.get())
                else ctx.getString(R.string.boxart_bulk_done, saved.get(), noName.get() + noImage.get()) +
                    (if (noName.get() + noImage.get() > 0) "\n\n" + ctx.getString(R.string.boxart_bulk_why, noName.get(), noImage.get()) else "") +
                    (if (failed.get() > 0) "\n\n" + ctx.getString(R.string.boxart_bulk_partial, failed.get()) else "")
        }
    }

    LaunchedEffect(reload) {
        // いつも読み直す（前の一覧があれば、それを出したまま）
        val list = withContext(Dispatchers.IO) { try { Library.load(ctx, folder) } catch (_: Exception) { null } }
        if (list == null) failed = true else games = list
    }

    fun launch(g: Game) {
        ctx.startActivity(GameActivity.intent(ctx, sys, RomScanner.docUri(folder.tree, g.file.docId), g.file.name, g.title, prefs.saveTree))
    }

    fun play(g: Game) {
        if (CoreManager.isInstalled(ctx, sys.core)) launch(g) else askCore = g
    }
    val pickBios = rememberBiosPicker { biosGame?.let { play(it) }; biosGame = null }

    GamesContent(
        sys = sys,
        games = games,
        failed = failed,
        showSearch = showSearch,
        query = query,
        onQuery = { query = it },
        boxart = boxart,
        art = { g -> BoxArt(folder, g, artVersion) },
        onShowBoxart = { prefs.showBoxart = true; boxart = true },
        onToggleSearch = { showSearch = !showSearch; if (!showSearch) query = "" },
        onRescan = { reload++ },
        onBack = onBack,
        onPlay = { g -> if (sys.bios != null && !BiosStore.has(ctx, sys.bios)) askBios = g else play(g) },
        onBulk = { startBulk() },
    )

    bulk?.let { (done, total) ->
        // 本数が多いと長くかかるので、そのあいだは画面を消さない（消えると通信が止まることがある）
        val view = androidx.compose.ui.platform.LocalView.current
        androidx.compose.runtime.DisposableEffect(view) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
        AlertDialog(
            onDismissRequest = {},
            containerColor = Win.Base, shape = Win.shape(26.dp),
            title = { Text(stringResource(R.string.boxart_bulk)) },
            text = {
                Column {
                    Text(if (total == 0) stringResource(R.string.boxart_bulk_preparing) else stringResource(R.string.boxart_bulk_progress, done, total), color = Win.Text)
                    VSpace(10)
                    if (total == 0) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Win.Accent)
                    else LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth(), color = Win.Accent)
                }
            },
            confirmButton = { TextButton(onClick = { bulkStop.set(true) }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    bulkResult?.let { msg ->
        AlertDialog(
            onDismissRequest = { bulkResult = null },
            containerColor = Win.Base, shape = Win.shape(26.dp),
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { bulkResult = null }) { Text(stringResource(R.string.ok)) } },
        )
    }

    askBios?.let { g ->
        AlertDialog(
            onDismissRequest = { askBios = null },
            containerColor = Win.Base, shape = Win.shape(26.dp),
            title = { Text("BIOS") },
            text = { Text(stringResource(R.string.bios_need, stringResource(sys.nameRes), sys.bios?.file ?: "")) },
            confirmButton = { TextButton(onClick = { askBios = null; biosGame = g; pickBios(sys) }) { Text(stringResource(R.string.bios_choose)) } },
            dismissButton = { TextButton(onClick = { askBios = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    askCore?.let { g ->
        AlertDialog(
            onDismissRequest = { askCore = null },
            containerColor = Win.Base, shape = Win.shape(26.dp),
            title = { Text(stringResource(R.string.core_download_title)) },
            text = { Text(stringResource(R.string.core_download_message, sys.coreLabel, stringResource(sys.nameRes))) },
            confirmButton = {
                TextButton(onClick = {
                    askCore = null
                    downloading = 0f
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            try {
                                CoreManager.download(ctx, sys.core) { read, total -> if (total > 0) downloading = read / total.toFloat() }
                            } catch (_: Exception) { false }
                        }
                        downloading = null
                        if (ok) launch(g) else downloadFailed = true
                    }
                }) { Text(stringResource(R.string.download)) }
            },
            dismissButton = { TextButton(onClick = { askCore = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    downloading?.let { p ->
        AlertDialog(
            onDismissRequest = {},
            containerColor = Win.Base, shape = Win.shape(26.dp),
            title = { Text(stringResource(R.string.core_downloading, sys.coreLabel)) },
            text = { LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = Win.Accent) },
            confirmButton = {},
        )
    }
    if (downloadFailed) {
        AlertDialog(
            onDismissRequest = { downloadFailed = false },
            containerColor = Win.Base, shape = Win.shape(26.dp),
            text = { Text(stringResource(R.string.core_download_failed)) },
            confirmButton = { TextButton(onClick = { downloadFailed = false }) { Text(stringResource(R.string.ok)) } },
        )
    }
}

@Composable
internal fun GamesContent(
    sys: GameSystem,
    games: List<Game>?,
    failed: Boolean,
    showSearch: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    boxart: Boolean,
    art: (@Composable (Game) -> Unit)?,
    onShowBoxart: () -> Unit,
    onToggleSearch: () -> Unit,
    onRescan: () -> Unit,
    onBack: () -> Unit,
    onPlay: (Game) -> Unit,
    onBulk: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().screenBackground().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
        // 上：戻る・機種の名前と本数・探す・調べ直す
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Win.Text) }
            Spacer(Modifier.width(10.dp))
            Orb(sys, 34.dp)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(sys.nameRes), color = Win.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (games != null) Text(stringResource(R.string.game_count, countText(games.size)), color = Win.Sub, fontSize = 12.sp)
            }
            RoundButton(onToggleSearch, size = 42.dp, pressed = showSearch) { Icon(Icons.Default.Search, stringResource(R.string.search), tint = Win.Text) }
            Spacer(Modifier.width(10.dp))
            RoundButton(onRescan, size = 42.dp) { Icon(Icons.Default.Refresh, stringResource(R.string.rescan), tint = Win.Text) }
        }
        if (showSearch) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 14.dp).face(24.dp, Face.INSET).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, null, tint = Win.Sub)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(stringResource(R.string.search_hint), color = Win.Sub, fontSize = 15.sp)
                    BasicTextField(query, onQuery, singleLine = true, cursorBrush = androidx.compose.ui.graphics.SolidColor(Win.Accent), textStyle = TextStyle(color = Win.Text, fontSize = 15.sp), modifier = Modifier.fillMaxWidth())
                }
            }
        }
        if (games != null && !boxart) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.boxart_offer), color = Win.Sub, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onShowBoxart) { Text(stringResource(R.string.boxart_show), color = Win.Accent) }
            }
        }
        if (games != null && games.isNotEmpty() && boxart) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onBulk) { Text(stringResource(R.string.boxart_bulk), color = Win.Accent) }
            }
        }
        // ゲームの一覧（Windows 版の右の欄と同じ形）
        Column(Modifier.fillMaxWidth().weight(1f).padding(bottom = 16.dp).face(24.dp, Face.LIST).padding(vertical = 10.dp)) {
            when {
                games == null && failed -> Text(stringResource(R.string.folder_missing), color = Win.ListText, modifier = Modifier.padding(20.dp))
                games == null -> Column(Modifier.padding(20.dp)) {
                    Text(stringResource(R.string.scanning), color = Win.ListSub)
                    VSpace(8)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Win.Accent)
                }
                games.isEmpty() -> Text(stringResource(R.string.no_games), color = Win.ListText, modifier = Modifier.padding(20.dp))
                else -> {
                    val q = query.trim()
                    val shown = if (q.isEmpty()) games else games.filter { it.title.contains(q, ignoreCase = true) }
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(shown, key = { it.file.docId }) { g ->
                            GameRow(g, if (boxart) art else null) { onPlay(g) }
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Win.Line)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GameRow(g: Game, art: (@Composable (Game) -> Unit)?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = if (art != null) 8.dp else 13.dp), verticalAlignment = Alignment.CenterVertically) {
        if (art != null) {
            art(g)
            Spacer(Modifier.width(14.dp))
        } else {
            // Windows 版と同じ、行の左の緑の点
            Box(Modifier.size(7.dp).background(Win.Ok, CircleShape))
            Spacer(Modifier.width(16.dp))
        }
        Text(g.title, color = Win.ListText, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** パッケージ画像の枠（画像が無いあいだは少しへこんだ四角） */
@Composable
internal fun BoxArtFrame(bmp: Bitmap?) {
    Box(Modifier.size(64.dp).face(8.dp, Face.INSET), contentAlignment = Alignment.Center) {
        bmp?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
    }
}

@Composable
private fun BoxArt(folder: SystemFolder, g: Game, version: Int) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, g.file.docId, version) {
        value = withContext(thumbDispatcher) {
            try {
                // パッケージ画像は CRC で探すので、初めてのときだけ ROM を読む（ここではネットにつながない。保存してある画像だけ出す）
                Library.crcOf(ctx, folder, g.file)?.let { Thumbnails.load(ctx, folder.sys, it, 200) }
            } catch (_: Exception) { null }
        }
    }
    BoxArtFrame(bmp)
}

// ---------- 設定 ----------

@Composable
private fun SettingsScreen(prefs: Prefs, onRestore: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var boxart by remember { mutableStateOf(prefs.showBoxart) }
    var cores by remember { mutableStateOf(CoreManager.installed(ctx)) }
    var checkResult by remember { mutableStateOf<String?>(null) }
    var saveTree by remember { mutableStateOf(prefs.saveTree) }
    val pickSave = rememberFolderPicker(write = true) { prefs.saveTree = it; saveTree = it }
    val biosSystems = remember { prefs.folders().map { it.sys }.filter { it.bios != null } }
    fun biosState() = biosSystems.mapNotNull { it.bios }.map { it.file to BiosStore.has(ctx, it) }
    var bios by remember { mutableStateOf(biosState()) }
    val pickBios = rememberBiosPicker { bios = biosState() }
    var askUpdate by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var updateResult by remember { mutableStateOf<String?>(null) }

    if (askUpdate) {
        AlertDialog(
            onDismissRequest = { askUpdate = false },
            containerColor = Win.Base, shape = Win.shape(26.dp),
            title = { Text(stringResource(R.string.cores_update)) },
            text = { Text(stringResource(R.string.cores_update_message, cores.size)) },
            confirmButton = {
                TextButton(onClick = {
                    askUpdate = false
                    val list = cores.map(CoreManager::nameOf)
                    updating = 0 to list.size
                    scope.launch {
                        var new = 0; var same = 0; var failed = 0
                        list.forEachIndexed { i, core ->
                            when (withContext(Dispatchers.IO) { CoreManager.update(ctx, core) }) {
                                CoreManager.Updated.NEW -> new++
                                CoreManager.Updated.SAME -> same++
                                CoreManager.Updated.FAILED -> failed++
                            }
                            updating = i + 1 to list.size
                        }
                        updating = null
                        cores = CoreManager.installed(ctx)
                        updateResult = ctx.getString(R.string.cores_update_done, new, same) +
                            (if (failed > 0) "\n\n" + ctx.getString(R.string.cores_update_failed, failed) else "")
                    }
                }) { Text(stringResource(R.string.update)) }
            },
            dismissButton = { TextButton(onClick = { askUpdate = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    updating?.let { (done, total) ->
        AlertDialog(
            onDismissRequest = {},
            containerColor = Win.Base, shape = Win.shape(26.dp),
            title = { Text(stringResource(R.string.cores_update)) },
            text = {
                Column {
                    Text(stringResource(R.string.cores_updating, done, total), color = Win.Text)
                    VSpace(10)
                    LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth(), color = Win.Accent)
                }
            },
            confirmButton = {},
        )
    }
    updateResult?.let { msg ->
        AlertDialog(
            onDismissRequest = { updateResult = null },
            containerColor = Win.Base, shape = Win.shape(26.dp),
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { updateResult = null }) { Text(stringResource(R.string.ok)) } },
        )
    }

    var choosingLanguage by remember { mutableStateOf(false) }
    if (choosingLanguage) {
        LanguageChooser(prefs.language, onDismiss = { choosingLanguage = false }) { tag ->
            choosingLanguage = false
            if (tag != prefs.language) {
                prefs.language = tag
                (ctx as? Activity)?.recreate()
            }
        }
    }

    SettingsContent(
        skin = Win.skin,
        onSkin = { prefs.skin = it.id; Win.skin = it },
        language = Lang.nameOf(prefs.language),
        onLanguage = { choosingLanguage = true },
        saveFolder = saveTree?.let { SystemFolder.labelOf(it) },
        onPickSave = pickSave,
        onUseAppFolder = { prefs.saveTree = null; saveTree = null },
        onRestore = onRestore,
        boxart = boxart,
        onBoxart = { boxart = it; prefs.showBoxart = it },
        cores = cores.map { it.name.removeSuffix("_libretro_android.so") },
        onDeleteCore = { name ->
            cores.firstOrNull { it.name.removeSuffix("_libretro_android.so") == name }?.let(CoreManager::delete)
            cores = CoreManager.installed(ctx)
        },
        onUpdateCores = { askUpdate = true },
        bios = bios,
        onPickBios = { i -> pickBios(biosSystems[i]) },
        checkResult = checkResult,
        onCheckUpdate = {
            scope.launch {
                val v = withContext(Dispatchers.IO) { UpdateChecker.latest() }
                if (v != null) prefs.latestVersion = v
                checkResult = when {
                    v == null -> ctx.getString(R.string.update_check_failed)
                    UpdateChecker.isNewer(v, BuildConfig.VERSION_NAME) -> ctx.getString(R.string.update_available, v) + "\n" + ctx.getString(R.string.update_how)
                    else -> ctx.getString(R.string.update_latest)
                }
            }
        },
        onOpenSite = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.SITE))) },
        onBack = onBack,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsContent(
    skin: Skin,
    onSkin: (Skin) -> Unit,
    language: String?,
    onLanguage: () -> Unit,
    saveFolder: String?,
    onPickSave: () -> Unit,
    onUseAppFolder: () -> Unit,
    onRestore: () -> Unit = {},
    boxart: Boolean,
    onBoxart: (Boolean) -> Unit,
    cores: List<String>,
    onDeleteCore: (String) -> Unit,
    onUpdateCores: () -> Unit = {},
    bios: List<Pair<String, Boolean>> = emptyList(),     // 追加した機種に要る BIOS の名前と、入っているか
    onPickBios: (Int) -> Unit = {},
    checkResult: String?,
    onCheckUpdate: () -> Unit,
    onOpenSite: () -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize().screenBackground().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Win.Text) }
            Spacer(Modifier.width(14.dp))
            Text(stringResource(R.string.settings), color = Win.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                Section(stringResource(R.string.theme)) { SkinPicker(skin, onSkin) }
            }
            item {
                Section(stringResource(R.string.language)) {
                    SoftPill(language ?: stringResource(R.string.language_auto), Modifier.fillMaxWidth(), onClick = onLanguage)
                }
            }
            item {
                Section(stringResource(R.string.save_folder)) {
                    Text(saveFolder ?: stringResource(R.string.save_folder_app), color = Win.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    // 長い訳は、ボタンの中で折らずに、ボタンごと次の行へ送る
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SoftPill(stringResource(R.string.choose_folder), onClick = onPickSave)
                        if (saveFolder != null) SoftPill(stringResource(R.string.use_app_folder), onClick = onUseAppFolder)
                    }
                    SoftPill(stringResource(R.string.restore), onClick = onRestore)
                }
            }
            item {
                Section(stringResource(R.string.boxart)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.boxart_help), color = Win.Text, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(10.dp))
                        Switch(checked = boxart, onCheckedChange = onBoxart, colors = SwitchDefaults.colors(checkedTrackColor = Win.Accent, checkedThumbColor = androidx.compose.ui.graphics.Color.White))
                    }
                }
            }
            item {
                Section(stringResource(R.string.cores)) {
                    if (cores.isEmpty()) Text(stringResource(R.string.no_cores), color = Win.Text, fontSize = 13.sp)
                    cores.forEach { name ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(name, color = Win.Text, modifier = Modifier.weight(1f))
                            IconButton(onClick = { onDeleteCore(name) }) { Icon(Icons.Default.Delete, stringResource(R.string.delete), tint = Win.Sub) }
                        }
                    }
                    if (cores.isNotEmpty()) SoftPill(stringResource(R.string.cores_update), onClick = onUpdateCores)
                }
            }
            if (bios.isNotEmpty()) {
                item {
                    Section("BIOS") {
                        bios.forEachIndexed { i, (file, ready) ->
                            Text(stringResource(if (ready) R.string.bios_ready else R.string.bios_none, file), color = Win.Text, fontSize = 14.sp)
                            SoftPill(stringResource(R.string.bios_choose), onClick = { onPickBios(i) })
                        }
                    }
                }
            }
            item {
                Section(stringResource(R.string.about)) {
                    Logo(size = 34, sub = "for Android")
                    Text(stringResource(R.string.version_label, BuildConfig.VERSION_NAME), color = Win.Text)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SoftPill(stringResource(R.string.update_check), onClick = onCheckUpdate)
                        SoftPill(stringResource(R.string.website), onClick = onOpenSite)
                    }
                    checkResult?.let { Text(it, color = Win.Text, fontSize = 13.sp) }
                    Text(stringResource(R.string.license_note), color = Win.Sub, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        }
    }
}

/** 設定の1つのまとまり（浮き出た面の中に、見出しと中身） */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().face(22.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Win.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

/** スキンを選ぶボタンの並び。丸は、そのスキンの地と主な色 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkinPicker(selected: Skin, onPick: (Skin) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Skins.all.forEach { s ->
            val on = s.id == selected.id
            Row(
                Modifier.face(22.dp, Face.BUTTON, 4.dp).then(if (on) Modifier.accent(22.dp).border(2.dp, Win.Accent, Win.shape(22.dp)) else Modifier)
                    .clip(Win.shape(22.dp)).clickable { onPick(s) }.padding(start = 9.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkinDot(s)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(s.nameRes), color = if (on) Win.OnAccent else Win.Text, fontSize = 14.sp)
            }
        }
    }
}

/** スキンの見本（外側が地の色、内側が主な色） */
@Composable
private fun SkinDot(s: Skin) {
    val ctx = LocalContext.current
    Box(
        Modifier.size(26.dp).clip(CircleShape).drawBehind {
            drawIntoCanvas { s.drawBackground(ctx, it.nativeCanvas, size.width, size.height, 1.dp.toPx()) }
            val r = android.graphics.RectF(size.width * 0.24f, size.height * 0.24f, size.width * 0.76f, size.height * 0.76f)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { shader = s.accent.shader(r) }
            drawIntoCanvas { it.nativeCanvas.drawOval(r, p) }
        }.border(1.dp, Win.Sub.copy(alpha = 0.5f), CircleShape),
    )
}

/** 言語を選ぶ窓。いちばん上は「端末の言語に合わせる」 */
@Composable
internal fun LanguageChooser(selected: String?, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    SoftDialog(onDismiss) {
        Text(stringResource(R.string.language), color = Win.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        VSpace(8)
        val choices = listOf<Pair<String?, String>>(null to stringResource(R.string.language_auto)) + Lang.all
        LazyColumn(Modifier.heightIn(max = 480.dp)) {
            items(choices) { (tag, name) ->
                val on = tag == selected
                Text(
                    name,
                    color = if (on) Win.OnAccent else Win.Text, fontSize = 16.sp,
                    modifier = Modifier.fillMaxWidth().then(if (on) Modifier.accent(14.dp) else Modifier)
                        .clip(Win.shape(14.dp)).clickable { onPick(tag) }.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        }
    }
}
