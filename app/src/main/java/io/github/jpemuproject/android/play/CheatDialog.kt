// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.play

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.jpemuproject.android.R
import io.github.jpemuproject.android.data.Cheat
import io.github.jpemuproject.android.data.CheatStore
import io.github.jpemuproject.android.data.CheatSupport
import io.github.jpemuproject.android.data.GameSystem

/**
 * 遊んでいる最中のメニューから開く、チートコードの一覧と入力の窓。
 * チェックを付けたものだけが効く。変えたらすぐ保存し、窓を閉じたときに onClose（変わったか）を呼ぶ。
 */
class CheatDialog(
    private val activity: Activity,
    private val theme: Int,
    private val sys: GameSystem,
    private val info: CheatSupport.Info,
    private val store: CheatStore,
    private val onClose: (Boolean) -> Unit,
) {
    private val ctx: Context = ContextThemeWrapper(activity, theme)
    private val dp = activity.resources.displayMetrics.density
    private val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private var changed = false

    private fun px(v: Int) = (v * dp).toInt()

    private fun label(text: String, size: Float) = TextView(ctx).apply { this.text = text; textSize = size }

    fun show() {
        fill()
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(24), px(8), px(24), 0)
            addView(rows)
            addView(label(activity.getString(R.string.cheat_note), 12f).apply { alpha = 0.7f; setPadding(0, px(8), 0, 0) })
        }
        val dialog = AlertDialog.Builder(activity, theme)
            .setTitle(R.string.cheats)
            .setView(ScrollView(ctx).apply { addView(body) })
            .setPositiveButton(R.string.ok, null)
            .setNeutralButton(R.string.cheat_add, null)
            .setOnDismissListener { onClose(changed) }
            .show()
        // 「追加」では一覧を閉じない
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { edit(-1) }
    }

    private fun commit(list: List<Cheat>) {
        changed = true
        store.save(list)
    }

    private fun titleOf(c: Cheat) = c.name.ifBlank { activity.getString(R.string.cheat_unnamed) }

    private fun fill() {
        rows.removeAllViews()
        if (store.list.isEmpty()) rows.addView(label(activity.getString(R.string.cheat_empty), 15f).apply { setPadding(0, px(6), 0, px(6)) })
        store.list.forEachIndexed { i, c ->
            rows.addView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(CheckBox(ctx).apply {
                    text = titleOf(c) + "\n" + CheatSupport.lines(c.code).joinToString("  ")
                    maxLines = 3
                    isChecked = c.enabled
                    setOnCheckedChangeListener { _, on -> commit(store.list.mapIndexed { k, v -> if (k == i) v.copy(enabled = on) else v }) }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(textButton(R.string.cheat_edit) { edit(i) })
                addView(textButton(R.string.delete) { confirmDelete(i) })
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun textButton(res: Int, onClick: () -> Unit) =
        Button(ctx, null, android.R.attr.borderlessButtonStyle).apply {
            setText(res)
            minWidth = 0
            minimumWidth = 0
            setOnClickListener { onClick() }
        }

    private fun confirmDelete(i: Int) {
        AlertDialog.Builder(activity, theme)
            .setMessage(activity.getString(R.string.cheat_confirm_delete, titleOf(store.list[i])))
            .setPositiveButton(R.string.delete) { _, _ -> commit(store.list.filterIndexed { k, _ -> k != i }); fill() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 読めない行を知らせる。「キャンセル」なら、入力の窓に戻って直せる */
    private fun confirmBad(bad: List<String>, isNew: Boolean, save: () -> Unit) {
        val shown = bad.take(5).joinToString("\n") + if (bad.size > 5) "\n…" else ""
        AlertDialog.Builder(activity, theme)
            .setMessage(activity.getString(R.string.cheat_bad_lines, shown))
            .setPositiveButton(if (isNew) R.string.cheat_add else R.string.cheat_save) { _, _ -> save() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 入力の窓。i が -1 なら新しく足す */
    private fun edit(i: Int) {
        val old = store.list.getOrNull(i)
        // 横画面でも、入力中に画面いっぱいの入力欄に切り替わらないようにする
        val noFull = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        val name = EditText(ctx).apply {
            hint = activity.getString(R.string.cheat_name)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = noFull or EditorInfo.IME_ACTION_NEXT
            setText(old?.name ?: "")
        }
        val code = EditText(ctx).apply {
            hint = activity.getString(R.string.cheat_code)
            // VISIBLE_PASSWORD は、日本語などのキーボードでも英数字の入力から始めてもらうため
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = noFull
            minLines = 2
            setText(old?.code ?: "")
        }
        val formats = (info.formats + activity.getString(R.string.cheat_raw)).joinToString(" / ")
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(24), px(8), px(24), 0)
            addView(name)
            addView(code)
            addView(label(activity.getString(R.string.cheat_example, info.example), 12f))
            addView(label(activity.getString(R.string.cheat_core_info, sys.coreLabel, formats), 12f).apply { alpha = 0.7f })
        }
        // 横画面でキーボードを出すと場所が少ないので、題名は付けない
        val dialog = AlertDialog.Builder(activity, theme)
            .setView(ScrollView(ctx).apply { addView(body) })
            .setPositiveButton(if (old == null) R.string.cheat_add else R.string.cheat_save, null)
            .setNegativeButton(R.string.cancel, null)
            .show()
        // キーボードが出ている間も「追加」を押せるように、窓を縮める
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val lines = CheatSupport.lines(code.text.toString())
            if (lines.isEmpty()) { code.requestFocus(); code.error = activity.getString(R.string.cheat_need_code); return@setOnClickListener }
            val new = Cheat(old?.enabled ?: true, name.text.toString().trim(), lines.joinToString("\n"))
            val save = {
                commit(if (old == null) store.list + new else store.list.mapIndexed { k, v -> if (k == i) new else v })
                fill()
                dialog.dismiss()
            }
            val bad = CheatSupport.parse(sys.core, sys.id, new.code).bad
            if (bad.isEmpty()) save() else confirmBad(bad, old == null, save)
        }
    }
}
