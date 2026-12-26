// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.play

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.DocumentsContract
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.jpemuproject.android.R
import io.github.jpemuproject.android.data.CheatStore
import io.github.jpemuproject.android.data.CheatSupport
import io.github.jpemuproject.android.data.CoreManager
import io.github.jpemuproject.android.data.Disc
import io.github.jpemuproject.android.data.GameSystem
import io.github.jpemuproject.android.data.NoSpaceException
import io.github.jpemuproject.android.data.Pad
import io.github.jpemuproject.android.data.RomLoader
import io.github.jpemuproject.android.data.RomScanner
import io.github.jpemuproject.android.data.SafDir
import io.github.jpemuproject.android.data.SaveRestore
import io.github.jpemuproject.android.data.SaveStore
import io.github.jpemuproject.android.data.SaveSync
import io.github.jpemuproject.android.data.Systems
import io.github.jpemuproject.android.data.WonderSwanRom
import io.github.jpemuproject.android.data.Prefs
import io.github.jpemuproject.android.look.Lang
import io.github.jpemuproject.android.look.Skin
import io.github.jpemuproject.android.look.Skins
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.concurrent.thread

/**
 * 遊ぶ画面（横画面）。別のプロセス（:game）で動き、終わるとプロセスごと閉じる。
 * コアの読み込み → ゲームの読み込み → バッテリーバックアップの読み込み → 描画を始める、の順に進める。
 */
class GameActivity : Activity() {

    companion object {
        private const val EXTRA_SYSTEM = "system"
        private const val EXTRA_URI = "uri"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SAVE_TREE = "saveTree"

        fun intent(ctx: Context, sys: GameSystem, uri: Uri, name: String, title: String, saveTree: Uri?) =
            Intent(ctx, GameActivity::class.java)
                .putExtra(EXTRA_SYSTEM, sys.id)
                .putExtra(EXTRA_URI, uri.toString())
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_SAVE_TREE, saveTree?.toString())
    }

    private lateinit var sys: GameSystem
    private lateinit var root: BezelLayout
    private lateinit var skin: Skin
    private var glView: GLSurfaceView? = null
    private var controls: TouchControlsView? = null
    private var loaded = false
    private var menuOpen = false
    private var exiting = false

    private var touchMask = 0
    private lateinit var pads: PadHub
    private var plugged = 1                          // コアにつないだコントローラーの数
    // アナログスティック（-1〜1）。画面のスティックとゲームパッドのスティックを足して渡す
    private var touchStickX = 0f
    private var touchStickY = 0f
    private var touchRX = 0f
    private var touchRY = 0f
    private val deviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) {}
        override fun onInputDeviceChanged(id: Int) {}
        /** 押したまま切れたときに、押しっぱなしにならないように */
        override fun onInputDeviceRemoved(id: Int) { pads.remove(id); pushPads() }
    }

    private lateinit var saves: SaveStore
    private var syncs: List<SaveSync> = emptyList()   // コアが自分で作るセーブを、選んだ保存先に写す
    private val io = Executors.newSingleThreadExecutor()   // セーブの読み書きは、全部ここで順番に行う
    private lateinit var cheats: CheatStore
    private lateinit var roms: RomLoader
    private var discs: List<Disc> = emptyList()      // 何枚組かのゲームの、全部のディスク
    private var disc = 0                             // いま入っているディスク
    @Volatile private var screenMode = 0             // 2画面の並べ方・画面の向き
    @Volatile private var gameKey = ""               // 画面の向きを覚えるための、ゲームの名前
    private val pad get() = sys.screens.getOrNull(screenMode)?.pad ?: sys.pad
    @Volatile private var saveErrorShown = false
    private val lastMemory = arrayOfNulls<ByteArray>(2)     // 前に保存した中身（SRAM と RTC）
    private val handler = Handler(Looper.getMainLooper())
    private val autosave = object : Runnable {
        override fun run() {
            saveAll(3_000)
            handler.postDelayed(this, 10_000)
        }
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 音が鳴っていない間も、音量ボタンで（着信音ではなく）ゲームの音量を変えられるように
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        sys = Systems.byId(intent.getStringExtra(EXTRA_SYSTEM) ?: "") ?: run { leave(); return }
        val uri = Uri.parse(intent.getStringExtra(EXTRA_URI))
        val name = intent.getStringExtra(EXTRA_NAME) ?: "game"
        val saveDir = File(filesDir, "saves/${sys.id}").apply { mkdirs() }
        val systemDir = File(filesDir, "system").apply { mkdirs() }
        val docId = DocumentsContract.getDocumentId(uri)
        roms = RomLoader(this, DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri)), sys, File(cacheDir, "rom"))

        pads = PadHub(sys.players)
        (getSystemService(INPUT_SERVICE) as InputManager).registerInputDeviceListener(deviceListener, handler)

        skin = Skins.byId(Prefs(this).skin)
        NativeBridge.setVolume(gainOf(Prefs(this).volume))
        screenMode = Prefs(this).screenMode(sys.id).coerceIn(0, maxOf(0, sys.screens.size - 1))
        root = BezelLayout(this, sys.screens.getOrNull(screenMode)?.aspect ?: sys.aspect, getString(R.string.play_menu), skin)
        val percent = TextView(this).apply { setTextColor(0xB0FFFFFF.toInt()); textSize = 13f }
        val loading = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(ProgressBar(context), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            addView(percent, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { topMargin = (48 * resources.displayMetrics.density).toInt() })
        }
        root.screen = loading
        setContentView(root)

        val gles = (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).deviceConfigurationInfo.reqGlEsVersion

        thread(name = "load") {
            var srm: ByteArray? = null
            var rtc: ByteArray? = null
            val error = if (gles < sys.gles) getString(R.string.play_no_gles) else try {
                // ParaLLEl N64 は、遊ぶたびにディスクの写しを system に作って残す（セーブは別に取ってある）
                systemDir.listFiles { f -> f.name.startsWith("parallel_n64_dd_") }?.forEach { it.delete() }
                discs = roms.discs(docId, name)
                disc = discs.indexOfFirst { it.docId == docId }.coerceAtLeast(0)
                // 何枚組かのゲームは、どのディスクから始めても同じセーブを使うように、1枚目の名前で保存する
                val base = RomScanner.safe((discs.firstOrNull()?.name ?: name).substringBeforeLast('.'))
                // ディスクの入れ替えに使った場所は、もう要らない
                File(cacheDir, "rom2").deleteRecursively()
                SaveStore.clean(filesDir)
                val saveTree = intent.getStringExtra(EXTRA_SAVE_TREE)
                val remote = saveTree?.let { SafDir(this, Uri.parse(it), SaveStore.dirName(this, sys)) }
                saves = SaveStore(filesDir, remote, sys.id, base)
                try {
                    SaveRestore.resume(filesDir, remote != null)      // 前のセーブに戻している途中で止まっていたら、続きをする
                    srm = saves.read("srm")
                    rtc = saves.read("rtc")
                    if (remote != null) syncs = sys.saveFiles.indices.map { SaveSync.of(filesDir, sys, it, remote, saveTree).apply { start() } }
                } catch (e: Exception) {
                    // 空のセーブで始めると、元のセーブを上書きして消してしまうので、始めない
                    android.util.Log.w("JPEmu", "cannot read saves", e)
                    throw IllegalStateException(getString(R.string.play_save_unreadable))
                }
                cheats = CheatStore(this, sys.id, base)
                val first = discs.getOrNull(disc) ?: Disc(docId, name)
                val rom = roms.prepare(first.docId, first.name) { p -> runOnUiThread { percent.text = getString(R.string.play_preparing, (p * 100).toInt().toString()) } }
                if (sys.turns) {
                    gameKey = base
                    screenMode = (Prefs(this).turn(sys.id, base) ?: if (WonderSwanRom.isTall(rom)) 1 else 0).coerceIn(0, sys.screens.size - 1)
                }
                (sys.options + (sys.screens.getOrNull(screenMode)?.options ?: emptyMap())).forEach { (k, v) -> NativeBridge.setVariable(k, v) }
                NativeBridge.setPadDevice(sys.padDevice)
                NativeBridge.loadCore(CoreManager.file(this, sys.core).path, systemDir.path, saveDir.path)
                    ?: NativeBridge.loadGame(rom.path)
            } catch (e: NoSpaceException) {
                getString(R.string.play_no_space, e.needMb.toString())
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            if (error == null) {
                srm?.let { NativeBridge.setMemory(NativeBridge.SRAM, it) }
                rtc?.let { NativeBridge.setMemory(NativeBridge.RTC, it) }
                lastMemory[NativeBridge.RTC] = rtc
                // ディスクシステムのセーブはディスクの中身そのもの。ゲームが書き込むまでは保存しない
                lastMemory[NativeBridge.SRAM] = srm ?: if (sys.disk) NativeBridge.getMemory(NativeBridge.SRAM) else null
                // 前に書き終わらなかったセーブがあれば、書いておく
                io.execute { try { saves.flush() } catch (_: Exception) { } }
            }
            runOnUiThread {
                if (error != null) {
                    AlertDialog.Builder(this, dialogTheme())
                        .setTitle(R.string.play_error)
                        .setMessage(error)
                        .setPositiveButton(android.R.string.ok) { _, _ -> exit() }
                        .setOnCancelListener { exit() }
                        .show()
                } else {
                    start()
                }
            }
        }
    }

    private fun start() {
        loaded = true
        val gl = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            // 3D のコアは GL の中身を作り直すのが苦手なので、裏に回っても消さないでおく
            preserveEGLContextOnPause = true
            setRenderer(object : GLSurfaceView.Renderer {
                private var w = 1
                private var h = 1
                private var lit = false
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) = NativeBridge.glInit()
                override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { w = width; h = height }
                override fun onDrawFrame(gl: GL10?) {
                    // 最初の絵が映ったら、枠のランプを緑にする
                    if (NativeBridge.glDraw(w, h) && !lit) { lit = true; runOnUiThread { root.lit = true } }
                }
            })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        glView = gl
        sys.screens.getOrNull(screenMode)?.let { root.aspect = it.aspect }
        root.screen = gl
        showControls()
        handler.postDelayed(autosave, 10_000)
        if (cheats.list.any { it.enabled }) applyCheats()
    }

    /** 画面のボタンを出す（画面の向きを変えたときは、並びごと出し直す） */
    private fun showControls() {
        val c = TouchControlsView(this, pad, skin, { touchMask = it; pushInput() }, { showMenu() }, { x, y -> touchStickX = x; touchStickY = y; pushAnalog() },
            { x, y -> touchRX = x; touchRY = y; pushAnalog() },
            if (sys.touch) { x, y, down -> NativeBridge.setPointer(x, y, down) } else null)
        controls = c
        root.controls = c
    }

    private fun pushInput() {
        for (port in 0 until sys.players) {
            var m = pads.buttons(port)
            if (port == 0) m = m or touchMask
            // FCEUmm は L・R をディスクの出し入れに使う。ゲームパッドでうっかり押さないように止め、メニューから入れ替える
            if (sys.disk) m = m and ((1 shl Pad.L) or (1 shl Pad.R)).inv()
            NativeBridge.setButtons(port, m)
        }
    }

    private fun pushAnalog() {
        fun v(a: Float) = (a.coerceIn(-1f, 1f) * 32767).toInt()
        for (port in 0 until sys.players) {
            val (lx, ly, rx, ry) = pads.sticks(port)
            val t = if (port == 0) 1 else 0
            NativeBridge.setAnalog(port, 0, v(lx + t * touchStickX), v(ly + t * touchStickY))
            NativeBridge.setAnalog(port, 1, v(rx + t * touchRX), v(ry + t * touchRY))
        }
    }

    private fun pushPads() { pushInput(); pushAnalog() }

    /** ボタンもスティックも、全部離したことにする */
    private fun clearInput() {
        controls?.clear()
        touchMask = 0
        touchStickX = 0f; touchStickY = 0f; touchRX = 0f; touchRY = 0f
        pads.clear()
        pushPads()
    }

    /** 何人目かのコントローラーを使い始めた。2人目からは、使い始めて初めてつなぐ（1人で遊ぶときの動きを変えないように） */
    private fun padState(e: android.view.InputEvent, used: Boolean): PadHub.State? {
        val d = e.device
        val real = d != null && !d.isVirtual &&
            (d.supportsSource(InputDevice.SOURCE_GAMEPAD) || d.supportsSource(InputDevice.SOURCE_JOYSTICK))
        val half = if (real && d.vendorId == 0x057E) when (d.productId) { 0x2006 -> 1; 0x2007 -> 2; else -> 0 } else 0
        val s = pads.state(e.deviceId, if (real) d.descriptor else "", half, used) ?: return null
        while (s.port >= plugged) {
            val port = plugged++
            post { NativeBridge.plugPad(port) }
        }
        return s
    }

    /** 描画のスレッドで実行して、終わるまで待つ */
    private fun <T> onGl(seconds: Long = 3, block: () -> T): T? {
        val gl = glView ?: return null
        var result: T? = null
        val latch = CountDownLatch(1)
        gl.queueEvent {
            try { result = block() } finally { latch.countDown() }
        }
        latch.await(seconds, TimeUnit.SECONDS)
        return result
    }

    /** 描画のスレッドで実行する（終わるのを待たない） */
    private fun post(block: () -> Unit) { glView?.queueEvent(block) }

    // ---------- セーブ ----------

    /**
     * 変わったセーブをファイルに書く（書くのは io のスレッド）。
     * quiet は、コアが自分で作るセーブのうち、最後に変わってからこの時間（ミリ秒）がたったものだけを写す
     */
    private fun saveAll(quiet: Long, seconds: Long = 3) {
        if (!loaded) return
        val now = onGl(seconds) { listOf(NativeBridge.getMemory(NativeBridge.SRAM), NativeBridge.getMemory(NativeBridge.RTC)) } ?: return
        io.execute {
            try {
                now.forEachIndexed { i, data ->
                    if (data == null || lastMemory[i]?.contentEquals(data) == true) return@forEachIndexed
                    saves.write(if (i == NativeBridge.RTC) "rtc" else "srm", data)
                    lastMemory[i] = data
                }
                syncs.forEach { it.push(quiet) }
            } catch (_: Exception) {
                if (!saveErrorShown) { saveErrorShown = true; runOnUiThread { toast(R.string.play_save_failed) } }
            }
        }
    }

    /**
     * クイックセーブ・クイックロードの前に、毎回確かめる（小さい画面では、隣の項目を押してしまいやすい）。
     * 閉じるまで、ゲームは止めたままにする
     */
    private fun askQuick(save: Boolean, byPad: Boolean) {
        var asked = false
        // time は、いまあるクイックセーブの日時（無ければ null、分からなければ 0）
        fun ask(time: Long?) {
            if (asked || exiting || isFinishing || isDestroyed) return
            asked = true
            if (!save && time == null) { toast(R.string.play_quickload_none); closeMenu(); return }
            val lines = buildList {
                if (!save) add(getString(R.string.quickload_lost)) else if (time != null) add(getString(R.string.quicksave_over))
                if (time != null && time > 0) add(getString(R.string.quicksave_time,
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, resources.configuration.locales[0]).format(Date(time))))
            }
            val text = lines.joinToString("\n")
            if (save) confirm(R.string.quicksave_ask, text, R.string.play_quicksave, byPad) { quickSave() }
            else confirm(R.string.quickload_ask, text, R.string.play_quickload, byPad) { quickLoad() }
        }
        io.execute {
            val time = try { saves.time("state") } catch (_: Exception) { 0L }
            runOnUiThread { ask(time) }
        }
        // 選んだフォルダがクラウドのときなど、すぐに分からなければ、日時なしで出す
        handler.postDelayed({ ask(0) }, 1_500)
    }

    /** メニューで選んだことを、する前に確かめる。閉じたら、ゲームに戻る */
    private fun confirm(title: Int, text: String, yes: Int, byPad: Boolean, run: () -> Unit) {
        val dialog = AlertDialog.Builder(this, dialogTheme())
            .setTitle(title)
            .setMessage(text.ifEmpty { null })
            .setPositiveButton(yes) { _, _ -> run() }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { closeMenu() }
            .show()
        // 続けて押したときに実行しないように、「やめる」を選んでおく
        if (byPad) dialog.getButton(AlertDialog.BUTTON_NEGATIVE).let { b -> whenFront(b) { b.requestFocusFromTouch() } }
    }

    private fun quickSave() = post {
        val t = try { saves.temp() } catch (_: Exception) { null }
        val r = if (t == null) 2 else NativeBridge.saveState(t.path)
        io.execute {
            val msg = if (r == 0) R.string.play_quicksave_failed else try {
                if (r != 1) throw IllegalStateException()
                saves.write("state", t!!)
                R.string.play_quicksave_done
            } catch (_: Exception) { R.string.play_save_failed }
            t?.delete()
            runOnUiThread { toast(msg) }
        }
    }

    private fun quickLoad() = io.execute {
        val t = try { saves.temp() } catch (_: Exception) { null }
        val found = try { t != null && saves.read("state", t) } catch (_: Exception) { null }
        if (found == true) post {
            val ok = NativeBridge.loadState(t!!.path)
            t.delete()
            runOnUiThread { toast(if (ok) R.string.play_quickload_done else R.string.play_quickload_failed) }
        } else {
            t?.delete()
            runOnUiThread { toast(if (found == null) R.string.play_save_unreadable else R.string.play_quickload_none) }
        }
    }

    private fun toast(res: Int) = toast(getString(res))

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // ---------- ディスクの面の入れ替え ----------

    /** 出す（R）→ 次の面を選ぶ（L）→ 入れる（R）。ゲームが「出した」と気づくように、少し間をあける */
    private fun swapDisk() {
        val l = 1 shl Pad.L
        val r = 1 shl Pad.R
        if (onGl { NativeBridge.press(intArrayOf(r, 0, l, 0, r, 0), intArrayOf(4, 40, 4, 40, 4, 4)) } != true) return
        handler.postDelayed({
            if (exiting) return@postDelayed
            // コアの知らせ「Disk 1 of 1 Side B Inserted」から、いまの面を読み取る
            val m = Regex("Disk (\\d+) of \\d+ Side (\\w) Inserted").find(onGl { NativeBridge.message() } ?: "") ?: return@postDelayed
            toast(getString(R.string.disk_changed, m.groupValues[1], m.groupValues[2]))
        }, 2_200)
    }

    /** 何枚組かのゲームの、別のディスクを選んでもらう */
    private fun chooseDisc() {
        AlertDialog.Builder(this, dialogTheme())
            .setTitle(R.string.disc_change)
            .setSingleChoiceItems(discs.map { it.name.substringBeforeLast('.') }.toTypedArray(), disc) { d, i ->
                d.dismiss()
                if (i != disc) insertDisc(i)
            }
            .setOnDismissListener { if (!busy) closeMenu() }
            .show()
    }

    private var busy = false            // ディスクを写している間

    private fun insertDisc(i: Int) {
        busy = true
        val wait = AlertDialog.Builder(this, dialogTheme()).setMessage(getString(R.string.play_preparing, "0")).setCancelable(false).show()
        thread(name = "disc") {
            val file = try {
                // 今のディスクはコアが読んでいるので、消さずに別の場所へ写す
                RomLoader(this, roms.tree, sys, File(cacheDir, if (disc2) "rom" else "rom2")).prepare(discs[i].docId, discs[i].name) { p ->
                    runOnUiThread { wait.setMessage(getString(R.string.play_preparing, (p * 100).toInt().toString())) }
                }
            } catch (_: Exception) { null }
            runOnUiThread {
                wait.dismiss()
                busy = false
                val ok = file != null && onGl { NativeBridge.insertDisc(file.path) } == true
                if (ok) { disc = i; disc2 = !disc2 }
                toast(getString(if (ok) R.string.disc_changed else R.string.disc_failed, discs[i].name.substringBeforeLast('.')))
                closeMenu()
            }
        }
    }

    private var disc2 = false           // いまのディスクが、2つ目の場所（rom2）にあるか

    // ---------- 2画面の並べ方・画面の向き ----------

    private fun nextScreenMode() {
        screenMode = (screenMode + 1) % sys.screens.size
        if (sys.turns) Prefs(this).setTurn(sys.id, gameKey, screenMode) else Prefs(this).setScreenMode(sys.id, screenMode)
        val m = sys.screens[screenMode]
        onGl { m.options.forEach { (k, v) -> NativeBridge.setVariable(k, v) } }
        root.aspect = m.aspect
        if (sys.turns) showControls()
    }

    // ---------- チート ----------

    /** ON のチートコードをコアに渡す */
    private fun applyCheats() {
        if (CheatSupport.formats(sys.core, sys.id) == null) return
        val all = CheatSupport.allForCore(sys.core, sys.id, cheats.list.filter { it.enabled }.map { it.code })
        onGl { NativeBridge.setCheats(all.codes.toTypedArray()) }
        // 効かないコードは、ON にした数に入れない
        toast(getString(R.string.cheat_applied, all.applied.toString()) +
            if (all.bad > 0) "\n" + getString(R.string.cheat_ignored, all.bad.toString()) else "")
        // お知らせは2行までしか出ないので、続けてもう1つ出す
        if (all.over > 0) toast(getString(R.string.cheat_over, all.over.toString()))
    }

    private fun showCheats() {
        val info = CheatSupport.formats(sys.core, sys.id)
        if (info == null) {
            AlertDialog.Builder(this, dialogTheme())
                .setMessage(getString(R.string.cheat_unsupported, sys.coreLabel))
                .setPositiveButton(R.string.ok, null)
                .setOnDismissListener { closeMenu() }
                .show()
            return
        }
        CheatDialog(this, dialogTheme(), sys, info, cheats) { changed ->
            if (changed) applyCheats()
            closeMenu()
        }.show()
    }

    // ---------- 音量 ----------

    /** 音に掛ける値。耳には割合の2乗が自然に聞こえ、小さいほうを細かく合わせられる */
    private fun gainOf(percent: Int) = (percent / 100f).let { it * it }

    /** 音量の窓。聞きながら合わせられるように、ゲームは動かしたままにして、画面も暗くしない */
    private fun showVolume() {
        val prefs = Prefs(this)
        val ctx = ContextThemeWrapper(this, dialogTheme())
        val dp = resources.displayMetrics.density
        fun text(v: Int) = getString(R.string.volume) + "　" + v + "%"
        val label = TextView(ctx).apply { textSize = 16f; text = text(prefs.volume) }
        val bar = SeekBar(ctx).apply {
            max = 100
            progress = prefs.volume
            keyProgressIncrement = 2          // コントローラーの左右で動かすとき
            contentDescription = getString(R.string.volume)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, v: Int, fromUser: Boolean) {
                    label.text = text(v)
                    NativeBridge.setVolume(gainOf(v))
                    if (fromUser) prefs.volume = v
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(label)
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (48 * dp).toInt()))
        }
        val dialog = AlertDialog.Builder(this, dialogTheme()).setView(body).setPositiveButton(R.string.ok, null).create()
        dialog.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(Gravity.BOTTOM)
        }
        dialog.show()
    }

    // ---------- メニュー ----------

    /** メニューの窓の明るさを、スキンに合わせる */
    private fun dialogTheme() =
        if (skin.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert

    /** byPad は、コントローラーで開いたとき */
    private fun showMenu(byPad: Boolean = false) {
        if (!loaded || menuOpen || exiting) return
        menuOpen = true
        clearInput()
        onGl { NativeBridge.setPaused(true) }
        var next = false                 // 続けて別の窓を開くときは、止めたままにする
        val items = buildList<Pair<Int, () -> Unit>> {
            add(R.string.play_resume to {})
            add(R.string.play_quicksave to { next = true; askQuick(true, byPad) })
            add(R.string.play_quickload to { next = true; askQuick(false, byPad) })
            if (sys.disk) add(R.string.disk_swap to { swapDisk() })
            if (discs.size >= 2) add(R.string.disc_change to { next = true; chooseDisc() })
            if (sys.screens.size >= 2) add((if (sys.turns) R.string.screen_turn else R.string.screen_change) to { nextScreenMode() })
            add(R.string.volume to { showVolume() })
            add(R.string.cheats to { next = true; showCheats() })
            add(R.string.play_reset to {
                next = true
                confirm(R.string.reset_ask, getString(R.string.reset_lost), R.string.play_reset, byPad) { onGl { NativeBridge.reset() } }
            })
            add(R.string.play_exit to { exit() })
        }
        // 横画面は低いので、項目が全部見えるように行の高さを画面に合わせる
        val dm = resources.displayMetrics
        val row = minOf(48 * dm.density, (dm.heightPixels - 120 * dm.density) / items.size).toInt()
        val adapter = object : ArrayAdapter<String>(ContextThemeWrapper(this, dialogTheme()), android.R.layout.simple_list_item_1, items.map { getString(it.first) }) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    textSize = 16f
                    minHeight = 0
                    minimumHeight = 0
                    height = row
                    setPadding((24 * dm.density).toInt(), 0, (24 * dm.density).toInt(), 0)
                }
        }
        AlertDialog.Builder(this, dialogTheme())
            .setTitle(intent.getStringExtra(EXTRA_TITLE))
            .setAdapter(adapter) { _, which -> items[which].second() }
            .setOnDismissListener { if (!next) closeMenu() }
            .show()
            .also { if (byPad) selectFirst(it.listView) }
    }

    /** 一番上の項目を選んでおく。そのままだと、下を押したときに一番下の「ゲーム終了」が選ばれる */
    private fun selectFirst(list: ListView) = whenFront(list) { list.requestFocusFromTouch(); list.setSelection(0) }

    /** 窓が前に出てから、block をする（項目を選んでおくのは、それからでないと効かない） */
    private fun whenFront(v: View, block: () -> Unit) {
        v.viewTreeObserver.addOnWindowFocusChangeListener(object : ViewTreeObserver.OnWindowFocusChangeListener {
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                if (!hasFocus) return
                v.viewTreeObserver.removeOnWindowFocusChangeListener(this)
                v.post(block)
            }
        })
    }

    /** メニューを閉じて、ゲームを続ける */
    private fun closeMenu() {
        menuOpen = false
        if (!exiting) post { NativeBridge.setPaused(false) }
    }

    /** セーブを書き終わってから、プロセスごと閉じる */
    private fun exit() {
        if (exiting) return
        exiting = true
        handler.removeCallbacks(autosave)
        if (!loaded) { leave(); return }
        // 時間がかかるときだけ、待っている印を出す
        handler.postDelayed({
            AlertDialog.Builder(this, dialogTheme()).setCancelable(false)
                .setView(ProgressBar(this).apply { val p = (24 * resources.displayMetrics.density).toInt(); setPadding(p, p, p, p) }).show()
        }, 500)
        thread(name = "exit") {
            saveAll(0, 15)
            onGl(30) { NativeBridge.unload() }
            // コアは、終わるときにセーブを書くことがある
            io.execute { try { syncs.forEach { it.push(0) } } catch (_: Exception) { } }
            io.shutdown()
            io.awaitTermination(60, TimeUnit.SECONDS)
            runOnUiThread { leave() }
        }
    }

    /**
     * 画面を閉じて、すぐにプロセスも終わらせる（コアは読み込み直せないことがあるため）。
     * onDestroy まで待つと、その間に始めた次のゲームが同じプロセスで動き出し、いっしょに終わってしまう
     */
    private fun leave() {
        finish()
        Process.killProcess(Process.myPid())
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (loaded) showMenu() else exit()
    }

    override fun onPause() {
        super.onPause()
        if (exiting) return                       // 終わるための保存を、別のスレッドでしている
        if (loaded) {
            clearInput()                          // 裏にいる間に離したボタンは知らされないので、押しっぱなしになる
            onGl { NativeBridge.setPaused(true) }
            saveAll(0)
            // 裏に回ると、いつ終わらされるか分からないので、少し待つ
            try { io.submit {}.get(3, TimeUnit.SECONDS) } catch (_: Exception) { }
        }
        glView?.onPause()
    }

    /** 通知の欄や音量の窓が前に出たとき。その間に離したボタンも知らされない */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && loaded && !exiting) { pads.clear(); pushPads() }
    }

    override fun onResume() {
        super.onResume()
        glView?.onResume()
        if (loaded && !menuOpen && !exiting) post { NativeBridge.setPaused(false) }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(autosave)
        (getSystemService(INPUT_SERVICE) as InputManager).unregisterInputDeviceListener(deviceListener)
        // 端末の都合で画面だけが消されたときも、次に新しいプロセスで始まるように閉じる
        Process.killProcess(Process.myPid())
    }

    // ---------- ゲームパッド ----------

    private fun padButton(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> Pad.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Pad.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> Pad.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Pad.RIGHT
        // 下のボタンが B、右のボタンが A（スーパーファミコンと同じ並び）
        KeyEvent.KEYCODE_BUTTON_A -> Pad.B
        KeyEvent.KEYCODE_BUTTON_B -> Pad.A
        KeyEvent.KEYCODE_BUTTON_X -> Pad.Y
        KeyEvent.KEYCODE_BUTTON_Y -> Pad.X
        KeyEvent.KEYCODE_BUTTON_L1 -> Pad.L
        KeyEvent.KEYCODE_BUTTON_R1 -> Pad.R
        KeyEvent.KEYCODE_BUTTON_L2 -> 12
        KeyEvent.KEYCODE_BUTTON_R2 -> 13
        KeyEvent.KEYCODE_BUTTON_THUMBL -> 14
        KeyEvent.KEYCODE_BUTTON_THUMBR -> 15
        KeyEvent.KEYCODE_BUTTON_START -> Pad.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> Pad.SELECT
        else -> null
    }

    private fun fromPad(e: android.view.InputEvent): Boolean {
        val s = e.source
        return s and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            s and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK ||
            s and InputDevice.SOURCE_DPAD == InputDevice.SOURCE_DPAD
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (loaded && !menuOpen) {
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
                if (event.action == KeyEvent.ACTION_UP) showMenu(true)
                return true
            }
            val b = padButton(event.keyCode)
            if (b != null && fromPad(event)) {
                // SELECT＋START の同時押しでも、メニューを開く（ガイドボタンの無いコントローラーのため。Windows 版と同じ）
                val down = event.action == KeyEvent.ACTION_DOWN
                val state = padState(event, down) ?: return true
                val menu = pads.key(state, b, down, event.repeatCount > 0)
                pushInput()
                if (menu) showMenu(true)
                // ゲームパッドで遊んでいる間は、画面のボタンを隠す
                controls?.visibility = View.GONE
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (loaded && !menuOpen && fromPad(event) && event.action == MotionEvent.ACTION_MOVE) {
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val x = event.getAxisValue(MotionEvent.AXIS_X)
            val y = event.getAxisValue(MotionEvent.AXIS_Y)
            // アナログスティックのある機種（N64 など）は、スティックをそのまま渡す。ない機種は十字キーの代わりにする
            val analog = sys.pad.stick || sys.pad.both
            var m = 0
            if (hx < -0.5f || (!analog && x < -0.5f)) m = m or (1 shl Pad.LEFT)
            if (hx > 0.5f || (!analog && x > 0.5f)) m = m or (1 shl Pad.RIGHT)
            if (hy < -0.5f || (!analog && y < -0.5f)) m = m or (1 shl Pad.UP)
            if (hy > 0.5f || (!analog && y > 0.5f)) m = m or (1 shl Pad.DOWN)
            // L2・R2 が軸（アナログのトリガー）のゲームパッド
            if (maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.5f) m = m or (1 shl Pad.Z)
            if (maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f) m = m or (1 shl 13)
            pad.dpad2?.let { (up, down, left, right) ->
                // バーチャルボーイ・ワンダースワン：右のスティックを2つ目の十字キーにする
                val rx = event.getAxisValue(MotionEvent.AXIS_Z)
                val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
                if (rx < -0.5f) m = m or (1 shl left)
                if (rx > 0.5f) m = m or (1 shl right)
                if (ry < -0.5f) m = m or (1 shl up)
                if (ry > 0.5f) m = m or (1 shl down)
            }
            // 十字キー・トリガー・スティックを、はっきり動かしたか
            val used = m != 0 || listOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ).any { kotlin.math.abs(event.getAxisValue(it)) > 0.5f }
            val state = padState(event, used) ?: return true
            if (m != state.axes) {
                state.axes = m
                pushInput()
                if (m != 0) controls?.visibility = View.GONE
            }
            if (analog) {
                val rx = event.getAxisValue(MotionEvent.AXIS_Z)
                val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
                if (x != state.lx || y != state.ly || rx != state.rx || ry != state.ry) {
                    state.lx = x; state.ly = y; state.rx = rx; state.ry = ry
                    pushAnalog()
                    if (maxOf(kotlin.math.abs(x), kotlin.math.abs(y), kotlin.math.abs(rx), kotlin.math.abs(ry)) > 0.5f) controls?.visibility = View.GONE
                }
            }
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // 画面にさわったら、画面のボタンをまた出す
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && controls?.visibility == View.GONE) controls?.visibility = View.VISIBLE
        return super.dispatchTouchEvent(ev)
    }
}
