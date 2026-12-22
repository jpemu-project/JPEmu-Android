// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.play

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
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
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ProgressBar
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
import io.github.jpemuproject.android.data.SaveStore
import io.github.jpemuproject.android.data.Systems
import io.github.jpemuproject.android.data.Prefs
import io.github.jpemuproject.android.look.Lang
import io.github.jpemuproject.android.look.Skin
import io.github.jpemuproject.android.look.Skins
import java.io.File
import java.util.concurrent.CountDownLatch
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
    private var keyMask = 0
    private var axisMask = 0
    // アナログスティック（-1〜1）。画面のスティックとゲームパッドのスティックを足して渡す
    private var touchStickX = 0f
    private var touchStickY = 0f
    private var touchRX = 0f
    private var touchRY = 0f
    private var padLX = 0f
    private var padLY = 0f
    private var padRX = 0f
    private var padRY = 0f

    private lateinit var saves: SaveStore
    private lateinit var cheats: CheatStore
    private lateinit var roms: RomLoader
    private var discs: List<Disc> = emptyList()      // 何枚組かのゲームの、全部のディスク
    private var disc = 0                             // いま入っているディスク
    private var screenMode = 0                       // 2画面の並べ方
    private var saveErrorShown = false
    private var lastSram: ByteArray? = null
    private val handler = Handler(Looper.getMainLooper())
    private val autosave = object : Runnable {
        override fun run() {
            saveSram()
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

        sys = Systems.byId(intent.getStringExtra(EXTRA_SYSTEM) ?: "") ?: run { finish(); return }
        val uri = Uri.parse(intent.getStringExtra(EXTRA_URI))
        val name = intent.getStringExtra(EXTRA_NAME) ?: "game"
        val saveDir = File(filesDir, "saves/${sys.id}").apply { mkdirs() }
        val systemDir = File(filesDir, "system").apply { mkdirs() }
        val docId = DocumentsContract.getDocumentId(uri)
        roms = RomLoader(this, DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri)), sys, File(cacheDir, "rom"))

        skin = Skins.byId(Prefs(this).skin)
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
            val error = if (gles < sys.gles) getString(R.string.play_no_gles) else try {
                // ParaLLEl N64 は、遊ぶたびにディスクの写しを system に作って残す（セーブは別に取ってある）
                systemDir.listFiles { f -> f.name.startsWith("parallel_n64_dd_") }?.forEach { it.delete() }
                discs = roms.discs(docId, name)
                disc = discs.indexOfFirst { it.docId == docId }.coerceAtLeast(0)
                // 何枚組かのゲームは、どのディスクから始めても同じセーブを使うように、1枚目の名前で保存する
                val base = RomScanner.safe((discs.firstOrNull()?.name ?: name).substringBeforeLast('.'))
                saves = SaveStore(this, intent.getStringExtra(EXTRA_SAVE_TREE)?.let(Uri::parse), sys, base)
                cheats = CheatStore(this, sys.id, base)
                val first = discs.getOrNull(disc) ?: Disc(docId, name)
                val rom = roms.prepare(first.docId, first.name) { p -> runOnUiThread { percent.text = getString(R.string.play_preparing, (p * 100).toInt().toString()) } }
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
                val data = try { saves.read("srm") } catch (_: Exception) { null }
                if (data != null) { NativeBridge.setSram(data); lastSram = data }
                // ディスクシステムのセーブはディスクの中身そのもの。ゲームが書き込むまでは保存しない
                else if (sys.disk) lastSram = NativeBridge.getSram()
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
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) = NativeBridge.glInit()
                override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { w = width; h = height }
                override fun onDrawFrame(gl: GL10?) = NativeBridge.glDraw(w, h)
            })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        glView = gl
        root.screen = gl
        val c = TouchControlsView(this, sys.pad, skin, { touchMask = it; pushInput() }, { showMenu() }, { x, y -> touchStickX = x; touchStickY = y; pushAnalog() },
            { x, y -> touchRX = x; touchRY = y; pushAnalog() },
            if (sys.touch) { x, y, down -> NativeBridge.setPointer(x, y, down) } else null)
        controls = c
        root.controls = c
        handler.postDelayed(autosave, 10_000)
        if (cheats.list.any { it.enabled }) applyCheats()
    }

    private fun pushInput() {
        var m = touchMask or keyMask or axisMask
        // FCEUmm は L・R をディスクの出し入れに使う。ゲームパッドでうっかり押さないように止め、メニューから入れ替える
        if (sys.disk) m = m and ((1 shl Pad.L) or (1 shl Pad.R)).inv()
        NativeBridge.setButtons(0, m)
    }

    private fun pushAnalog() {
        fun v(a: Float) = (a.coerceIn(-1f, 1f) * 32767).toInt()
        NativeBridge.setAnalog(0, 0, v(touchStickX + padLX), v(touchStickY + padLY))
        NativeBridge.setAnalog(0, 1, v(touchRX + padRX), v(touchRY + padRY))
    }

    /** 描画のスレッドで実行して、終わるまで待つ */
    private fun <T> onGl(block: () -> T): T? {
        val gl = glView ?: return null
        var result: T? = null
        val latch = CountDownLatch(1)
        gl.queueEvent {
            try { result = block() } finally { latch.countDown() }
        }
        latch.await(3, TimeUnit.SECONDS)
        return result
    }

    // ---------- セーブ ----------

    /** バッテリーバックアップを、変わっていればファイルに書く */
    private fun saveSram() {
        if (!loaded) return
        val data = onGl { NativeBridge.getSram() } ?: return
        if (lastSram?.contentEquals(data) == true) return
        try {
            saves.write("srm", data)
            lastSram = data
        } catch (_: Exception) {
            if (!saveErrorShown) { saveErrorShown = true; toast(R.string.play_save_failed) }
        }
    }

    private fun quickSave() {
        val data = onGl { NativeBridge.saveState() }
        if (data == null) { toast(R.string.play_quicksave_failed); return }
        try { saves.write("state", data) } catch (_: Exception) { toast(R.string.play_save_failed); return }
        toast(R.string.play_quicksave_done)
    }

    private fun quickLoad() {
        val data = try { saves.read("state") } catch (_: Exception) { null } ?: run { toast(R.string.play_quickload_none); return }
        val ok = onGl { NativeBridge.loadState(data) } == true
        toast(if (ok) R.string.play_quickload_done else R.string.play_quickload_failed)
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

    // ---------- 2画面の並べ方 ----------

    private fun nextScreenMode() {
        screenMode = (screenMode + 1) % sys.screens.size
        Prefs(this).setScreenMode(sys.id, screenMode)
        val m = sys.screens[screenMode]
        onGl { m.options.forEach { (k, v) -> NativeBridge.setVariable(k, v) } }
        root.aspect = m.aspect
    }

    // ---------- チート ----------

    /** ON のチートコードをコアに渡す */
    private fun applyCheats() {
        val on = cheats.list.filter { it.enabled }
        onGl { NativeBridge.setCheats(on.flatMap { CheatSupport.forCore(sys.core, it.code) }.toTypedArray()) }
        toast(getString(R.string.cheat_applied, on.size.toString()))
    }

    private fun showCheats() {
        val info = CheatSupport.formats(sys.core)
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

    // ---------- メニュー ----------

    /** メニューの窓の明るさを、スキンに合わせる */
    private fun dialogTheme() =
        if (skin.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert

    private fun showMenu() {
        if (!loaded || menuOpen) return
        menuOpen = true
        controls?.clear()
        keyMask = 0; axisMask = 0; touchMask = 0
        pushInput()
        touchStickX = 0f; touchStickY = 0f; touchRX = 0f; touchRY = 0f; padLX = 0f; padLY = 0f; padRX = 0f; padRY = 0f
        pushAnalog()
        onGl { NativeBridge.setPaused(true) }
        var next = false                 // 続けて別の窓を開くときは、止めたままにする
        val items = buildList<Pair<Int, () -> Unit>> {
            add(R.string.play_resume to {})
            add(R.string.play_quicksave to { quickSave() })
            add(R.string.play_quickload to { quickLoad() })
            if (sys.disk) add(R.string.disk_swap to { swapDisk() })
            if (discs.size >= 2) add(R.string.disc_change to { next = true; chooseDisc() })
            if (sys.screens.size >= 2) add(R.string.screen_change to { nextScreenMode() })
            add(R.string.cheats to { next = true; showCheats() })
            add(R.string.play_reset to { onGl { NativeBridge.reset() } })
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
    }

    /** メニューを閉じて、ゲームを続ける */
    private fun closeMenu() {
        menuOpen = false
        if (!exiting) onGl { NativeBridge.setPaused(false) }
    }

    private fun exit() {
        if (exiting) return
        exiting = true
        handler.removeCallbacks(autosave)
        if (loaded) {
            saveSram()
            onGl { NativeBridge.unload() }
        }
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (loaded) showMenu() else exit()
    }

    override fun onPause() {
        super.onPause()
        if (loaded && !exiting) {
            saveSram()
            onGl { NativeBridge.setPaused(true) }
        }
        glView?.onPause()
    }

    override fun onResume() {
        super.onResume()
        glView?.onResume()
        if (loaded && !menuOpen && !exiting) onGl { NativeBridge.setPaused(false) }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(autosave)
        // コアは読み込み直せないことがあるので、遊ぶ画面のプロセスごと閉じる
        if (isFinishing) Process.killProcess(Process.myPid())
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
                if (event.action == KeyEvent.ACTION_UP) showMenu()
                return true
            }
            val b = padButton(event.keyCode)
            if (b != null && fromPad(event)) {
                keyMask = if (event.action == KeyEvent.ACTION_DOWN) keyMask or (1 shl b) else keyMask and (1 shl b).inv()
                pushInput()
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
            sys.pad.dpad2?.let { (up, down, left, right) ->
                // バーチャルボーイ・ワンダースワン：右のスティックを2つ目の十字キーにする
                val rx = event.getAxisValue(MotionEvent.AXIS_Z)
                val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
                if (rx < -0.5f) m = m or (1 shl left)
                if (rx > 0.5f) m = m or (1 shl right)
                if (ry < -0.5f) m = m or (1 shl up)
                if (ry > 0.5f) m = m or (1 shl down)
            }
            if (m != axisMask) {
                axisMask = m
                pushInput()
                if (m != 0) controls?.visibility = View.GONE
            }
            if (analog) {
                val rx = event.getAxisValue(MotionEvent.AXIS_Z)
                val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
                if (x != padLX || y != padLY || rx != padRX || ry != padRY) {
                    padLX = x; padLY = y; padRX = rx; padRY = ry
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
