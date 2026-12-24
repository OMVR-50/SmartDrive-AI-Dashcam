package com.forthing.dashcam

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/** FrameLayout that records every touch so the Developer Center can auto-lock after inactivity. */
class TouchFrame(c: Context) : FrameLayout(c) {
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        AdminApi.touch()
        return false
    }
}

/**
 * Hidden Forthing Developer Center (Settings → tap the Forthing logo 7 times).
 * Fingerprint + administrator password. Every change is checked again by the server.
 */
class DevCenter(
    private val act: AppCompatActivity,
    private val onExit: () -> Unit,
    private val onPublished: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val rootView = TouchFrame(act)
    private var draft = JSONObject()
    private val lockMs = 5 * 60_000L
    private val prefs = act.getSharedPreferences("forthing_dev", Context.MODE_PRIVATE)

    private val autoLock = object : Runnable {
        override fun run() {
            if (AdminApi.token != null && System.currentTimeMillis() - AdminApi.lastActive > lockMs) {
                toast("Developer Center locked (5 min inactive)")
                lock()
                return
            }
            handler.postDelayed(this, 15_000L)
        }
    }

    fun view(): View {
        rootView.removeAllViews()
        if (AdminApi.token != null) showPanel() else showLogin()
        return rootView
    }

    fun lock() {
        handler.removeCallbacks(autoLock)
        val wasOpen = AdminApi.token != null || Remote.adminUnlocked
        AdminApi.logout()
        Remote.adminUnlocked = false
        if (wasOpen) onExit()
    }

    private fun toast(s: String) = Toast.makeText(act, s, Toast.LENGTH_SHORT).show()

    private fun input(hint: String, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT): EditText {
        val e = EditText(act)
        e.hint = hint
        e.setText(value)
        e.inputType = type
        e.textSize = 14f
        e.setTextColor(Palette.TEXT)
        e.setHintTextColor(Palette.MUTED)
        e.background = Ui.bg(act, Palette.SURFACE2, 12, Palette.STROKE)
        e.setPadding(act.dp(12), act.dp(10), act.dp(12), act.dp(10))
        return e
    }

    private fun chips(options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = Ui.row(act)
        val list = mutableListOf<TextView>()
        fun style(t: TextView, sel: Boolean) {
            t.background = Ui.bg(act, if (sel) Palette.RED else Palette.SURFACE2, 10, if (sel) 0 else Palette.STROKE)
            t.setTextColor(if (sel) Color.WHITE else Palette.MUTED)
        }
        options.forEachIndexed { i, label ->
            val t = Ui.text(act, label, 12f, Palette.TEXT, true)
            t.gravity = Gravity.CENTER
            t.setPadding(0, act.dp(8), 0, act.dp(8))
            t.setOnClickListener { v ->
                Anim.press(v)
                list.forEachIndexed { j, c -> style(c, j == i) }
                onPick(i)
            }
            style(t, i == selected)
            list.add(t)
            row.addView(t, Ui.weight(act, 2))
        }
        return row
    }

    private fun title(parent: LinearLayout, s: String) {
        parent.addView(Ui.text(act, s, 16f, Palette.RED_LIGHT, true), Ui.lp(act, 0, 8))
    }

    // ------------------------------------------------------------------ login

    private fun failCount() = prefs.getInt("fails", 0)
    private fun lockedUntil() = prefs.getLong("locked_until", 0L)

    private fun showLogin() {
        rootView.removeAllViews()
        val col = Ui.column(act)
        col.setPadding(act.dp(20), act.dp(20), act.dp(20), act.dp(20))
        col.gravity = Gravity.CENTER_HORIZONTAL
        val logo = ImageView(act)
        logo.setImageResource(R.drawable.forthing_logo)
        col.addView(logo, LinearLayout.LayoutParams(act.dp(90), act.dp(90)))
        Anim.badgeSpin(logo)
        val t = Ui.text(act, "FORTHING DEVELOPER CENTER", 18f, Palette.TEXT, true)
        t.gravity = Gravity.CENTER
        t.letterSpacing = 0.08f
        col.addView(t, Ui.lp(act, 12, 4))
        val st = Ui.text(act, "Fingerprint + administrator password", 12f, Palette.MUTED)
        st.gravity = Gravity.CENTER
        col.addView(st, Ui.lp(act, 0, 16))

        if (!Remote.configured) {
            val c = Ui.card(act)
            c.addView(Ui.text(act, "Cloud not connected", 15f, Palette.AMBER, true))
            c.addView(Ui.text(act, "This build has no Forthing cloud keys. Add the GitHub secrets FORTHING_SUPABASE_URL and FORTHING_SUPABASE_ANON_KEY, then rebuild (see V9-SETUP.md).", 12f, Palette.TEXT))
            col.addView(c, Ui.lp(act, 0, 12))
            col.addView(Ui.button(act, "Back", Palette.SURFACE2, Palette.TEXT) { onExit() }, Ui.lp(act, 0, 0))
            rootView.addView(Ui.scroll(act, col), FrameLayout.LayoutParams(MATCH, MATCH))
            return
        }

        val mail = input("Administrator e-mail", prefs.getString("email", "") ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val pass = input("Password", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        col.addView(mail, Ui.lp(act, 0, 8))
        col.addView(pass, Ui.lp(act, 0, 12))
        val msg = Ui.text(act, "", 12f, Palette.AMBER)
        msg.gravity = Gravity.CENTER
        col.addView(msg, Ui.lp(act, 0, 10))
        col.addView(Ui.button(act, "UNLOCK WITH FINGERPRINT") {
            val now = System.currentTimeMillis()
            if (now < lockedUntil()) {
                msg.text = "Too many attempts. Try again in ${((lockedUntil() - now) / 60_000L) + 1} min."
                return@button
            }
            if (mail.text.isBlank() || pass.text.isEmpty()) {
                msg.text = "Enter e-mail and password"
                return@button
            }
            fingerprint(msg) { signIn(mail.text.toString(), pass.text.toString(), msg) }
        }, Ui.lp(act, 0, 8))
        col.addView(Ui.button(act, "Cancel", Palette.SURFACE2, Palette.TEXT) { onExit() }, Ui.lp(act, 0, 0))
        rootView.addView(Ui.scroll(act, col), FrameLayout.LayoutParams(MATCH, MATCH))
        Anim.stagger(col)
    }

    private fun fingerprint(msg: TextView, onOk: () -> Unit) {
        val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK
        val can = BiometricManager.from(act).canAuthenticate(auth)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            msg.text = "Fingerprint is not set up on this phone. Add a fingerprint in phone Settings → Security first."
            return
        }
        val prompt = BiometricPrompt(act, ContextCompat.getMainExecutor(act), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onOk()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                msg.text = errString.toString()
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Forthing Developer Center")
            .setSubtitle("Confirm it's you")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(auth)
            .build()
        prompt.authenticate(info)
    }

    private fun signIn(mail: String, pass: String, msg: TextView) {
        msg.text = "Checking administrator account…"
        thread {
            val err = AdminApi.login(mail, pass)
            act.runOnUiThread {
                if (err == null) {
                    prefs.edit().putInt("fails", 0).putString("email", mail.trim()).apply()
                    Remote.adminUnlocked = true
                    handler.postDelayed(autoLock, 15_000L)
                    showPanel()
                } else {
                    val f = failCount() + 1
                    val e = prefs.edit().putInt("fails", f)
                    if (f >= 5) e.putLong("locked_until", System.currentTimeMillis() + 5 * 60_000L).putInt("fails", 0)
                    e.apply()
                    msg.text = err + if (f >= 5) " – locked for 5 minutes" else " (${5 - f} attempts left)"
                }
            }
        }
    }

    // ------------------------------------------------------------------ panel

    private fun showPanel() {
        rootView.removeAllViews()
        draft = JSONObject(Remote.config.toString())
        val col = Ui.column(act)
        col.setPadding(act.dp(14), act.dp(8), act.dp(14), act.dp(30))

        val head = Ui.card(act, 14)
        head.addView(Ui.text(act, "🛠 DEVELOPER CENTER", 18f, Palette.TEXT, true))
        head.addView(Ui.text(act, "Signed in: ${AdminApi.email}\nLive config #${Remote.configId} · auto-lock after 5 min", 11f, Palette.MUTED))
        val hr = Ui.row(act)
        hr.addView(Ui.button(act, "Lock", Palette.SURFACE2, Palette.TEXT) { lock() }, Ui.weight(act))
        hr.addView(Ui.button(act, "Reload", Palette.SURFACE2, Palette.TEXT) {
            Remote.sync { showPanel() }
        }, Ui.weight(act))
        head.addView(hr, Ui.lp(act, 10, 0))
        col.addView(head, Ui.lp(act, 0, 12))

        // features
        val fc = Ui.card(act)
        title(fc, "🎛 Features")
        fc.addView(Ui.text(act, "Free = everyone · Premium = licensed phones · Off = nobody (developers only)", 11f, Palette.MUTED), Ui.lp(act, 0, 8))
        val modes = listOf(Remote.FREE, Remote.PREMIUM, Remote.OFF)
        val feats = draft.getJSONObject("features")
        for ((key, label) in Features.ALL) {
            fc.addView(Ui.text(act, label, 13f, Palette.TEXT, true), Ui.lp(act, 4, 4))
            val cur = modes.indexOf(feats.optString(key, Features.defaultMode(key))).coerceAtLeast(0)
            fc.addView(chips(listOf("Free", "Premium 👑", "Off"), cur) { i -> feats.put(key, modes[i]) }, Ui.lp(act, 0, 6))
        }
        col.addView(fc, Ui.lp(act, 0, 12))

        // appearance & announcement
        val ac = Ui.card(act)
        title(ac, "🎨 Appearance & announcement")
        ac.addView(Ui.text(act, "Accent colour for all users", 12f, Palette.MUTED))
        val names = Palette.ACCENTS
        ac.addView(chips(listOf("Red", "Orange", "Blue", "Gold", "Green"), names.indexOf(draft.optString("accent", "red")).coerceAtLeast(0)) { i ->
            draft.put("accent", names[i])
        }, Ui.lp(act, 4, 10))
        val ann = input("Announcement shown on every dashboard (empty = none)", draft.optString("announcement", ""))
        ann.minLines = 2
        ac.addView(ann, Ui.lp(act, 0, 6))
        val levels = listOf("info", "warning")
        ac.addView(chips(listOf("Info", "Warning"), levels.indexOf(draft.optString("announcement_level", "info")).coerceAtLeast(0)) { i ->
            draft.put("announcement_level", levels[i])
        }, Ui.lp(act, 0, 10))
        ac.addView(Ui.text(act, "Force update: minimum version code (this build = ${BuildConfig.VERSION_CODE}, 0 = off)", 12f, Palette.MUTED))
        val minV = input("0", draft.optInt("min_version_code", 0).toString(), InputType.TYPE_CLASS_NUMBER)
        ac.addView(minV, Ui.lp(act, 4, 6))
        val upd = input("Download link for the new APK", draft.optString("update_url", ""))
        ac.addView(upd, Ui.lp(act, 0, 0))
        col.addView(ac, Ui.lp(act, 0, 12))

        // publish
        val pc = Ui.card(act)
        title(pc, "🚀 Publish to all users")
        val note = input("What changed? (saved in history)")
        pc.addView(note, Ui.lp(act, 0, 8))
        pc.addView(Ui.button(act, "PUBLISH CHANGES LIVE") {
            draft.put("announcement", ann.text.toString().trim())
            draft.put("min_version_code", minV.text.toString().toIntOrNull() ?: 0)
            draft.put("update_url", upd.text.toString().trim())
            confirmPublish(draft, note.text.toString().ifBlank { "Update" })
        }, Ui.lp(act, 0, 0))
        pc.addView(Ui.text(act, "Phones with the app open receive changes within about 1 minute; others when they next open the app.", 11f, Palette.MUTED), Ui.lp(act, 8, 0))
        col.addView(pc, Ui.lp(act, 0, 12))

        // licences
        val lc = Ui.card(act)
        title(lc, "👑 Licences")
        lc.addView(Ui.text(act, "Each phone shows its Device ID in Settings. Give it Premium or Developer access here.", 11f, Palette.MUTED), Ui.lp(act, 0, 8))
        val devIn = input("Device ID (FDC-…)")
        lc.addView(devIn, Ui.lp(act, 0, 6))
        var tierPick = 1
        val tiers = listOf(Remote.FREE, Remote.PREMIUM, Remote.DEV)
        lc.addView(chips(listOf("Free", "Premium", "Developer"), 1) { i -> tierPick = i }, Ui.lp(act, 0, 6))
        var daysPick = 0
        val daysList = listOf<Int?>(null, 365, 30, 7)
        lc.addView(chips(listOf("Forever", "1 year", "30 days", "7 days"), 0) { i -> daysPick = i }, Ui.lp(act, 0, 8))
        val licMsg = Ui.text(act, "", 12f, Palette.TEXT)
        lc.addView(Ui.button(act, "APPLY LICENCE") {
            val id = devIn.text.toString().trim()
            if (id.length < 20) {
                licMsg.text = "Enter the full Device ID"
                return@button
            }
            applyLicence(id, tiers[tierPick], daysList[daysPick], licMsg)
        }, Ui.lp(act, 0, 6))
        lc.addView(licMsg, Ui.lp(act, 0, 6))
        val devList = Ui.column(act)
        lc.addView(Ui.button(act, "Show registered phones", Palette.SURFACE2, Palette.TEXT) { loadDevices(devList, devIn) }, Ui.lp(act, 0, 6))
        lc.addView(devList)
        col.addView(lc, Ui.lp(act, 0, 12))

        // history & audit
        val hc = Ui.card(act)
        title(hc, "🕘 History & rollback")
        val hist = Ui.column(act)
        hc.addView(Ui.button(act, "Show published versions", Palette.SURFACE2, Palette.TEXT) { loadHistory(hist) }, Ui.lp(act, 0, 6))
        hc.addView(hist)
        val audit = Ui.column(act)
        hc.addView(Ui.button(act, "Show security log", Palette.SURFACE2, Palette.TEXT) { loadAudit(audit) }, Ui.lp(act, 6, 6))
        hc.addView(audit)
        col.addView(hc, Ui.lp(act, 0, 12))

        rootView.addView(Ui.scroll(act, col), FrameLayout.LayoutParams(MATCH, MATCH))
        Anim.stagger(col)
    }

    private fun summary(cfg: JSONObject): String {
        val old = Remote.config
        val lines = mutableListOf<String>()
        val of = old.optJSONObject("features") ?: JSONObject()
        val nf = cfg.optJSONObject("features") ?: JSONObject()
        for ((k, label) in Features.ALL) {
            val a = of.optString(k, Features.defaultMode(k))
            val b = nf.optString(k, Features.defaultMode(k))
            if (a != b) lines.add("• $label: $a → $b")
        }
        for (k in listOf("accent", "announcement", "announcement_level", "min_version_code", "update_url")) {
            val a = old.opt(k)?.toString() ?: ""
            val b = cfg.opt(k)?.toString() ?: ""
            if (a != b) lines.add("• $k: \"${a.take(40)}\" → \"${b.take(40)}\"")
        }
        return if (lines.isEmpty()) "No changes compared with the live version." else lines.joinToString("\n")
    }

    private fun confirmPublish(cfg: JSONObject, note: String) {
        AdminApi.touch()
        AlertDialog.Builder(act)
            .setTitle("Publish to all users?")
            .setMessage(summary(cfg))
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Publish") { _, _ ->
                val copy = JSONObject(cfg.toString())
                thread {
                    val err = try {
                        AdminApi.publish(copy, note)
                        null
                    } catch (e: Exception) {
                        e.message
                    }
                    act.runOnUiThread {
                        if (err != null) {
                            toast("Publish failed: $err")
                        } else {
                            toast("Published ✓ – users update within ~1 minute")
                            Remote.sync {
                                onPublished()
                                showPanel()
                            }
                        }
                    }
                }
            }
            .show()
    }

    private fun applyLicence(id: String, tier: String, days: Int?, msg: TextView) {
        AdminApi.touch()
        msg.text = "Saving…"
        thread {
            val err = try {
                AdminApi.setLicense(id, tier, days, "Set from Developer Center")
                null
            } catch (e: Exception) {
                e.message
            }
            act.runOnUiThread {
                msg.text = err ?: "✓ $tier licence saved for ${id.take(16)}… (active on that phone within ~1 minute)"
            }
        }
    }

    private fun loadDevices(box: LinearLayout, devIn: EditText) {
        AdminApi.touch()
        box.removeAllViews()
        box.addView(Ui.text(act, "Loading…", 12f, Palette.MUTED))
        thread {
            val res = try {
                Pair(AdminApi.devices(), AdminApi.licenses())
            } catch (e: Exception) {
                null
            }
            act.runOnUiThread {
                box.removeAllViews()
                if (res == null) {
                    box.addView(Ui.text(act, "Could not load phones (check internet)", 12f, Palette.AMBER))
                    return@runOnUiThread
                }
                val tiers = mutableMapOf<String, String>()
                val lic: JSONArray = res.second
                for (i in 0 until lic.length()) {
                    val o = lic.optJSONObject(i) ?: continue
                    tiers[o.optString("device_id")] = o.optString("tier")
                }
                val devs: JSONArray = res.first
                box.addView(Ui.text(act, "${devs.length()} phones", 12f, Palette.MUTED), Ui.lp(act, 4, 4))
                for (i in 0 until devs.length()) {
                    val o = devs.optJSONObject(i) ?: continue
                    val id = o.optString("device_id")
                    val r = Ui.card(act, 10)
                    r.addView(Ui.text(act, o.optString("model") + " · v" + o.optString("app_version") + " · " + (tiers[id] ?: Remote.FREE), 12f, Palette.TEXT, true))
                    r.addView(Ui.text(act, id + "\nlast seen " + o.optString("last_seen").take(16).replace('T', ' '), 10f, Palette.MUTED))
                    r.setOnClickListener {
                        devIn.setText(id)
                        toast("Device ID copied into the licence box")
                    }
                    box.addView(r, Ui.lp(act, 0, 6))
                }
            }
        }
    }

    private fun loadHistory(box: LinearLayout) {
        AdminApi.touch()
        box.removeAllViews()
        thread {
            val arr = try {
                AdminApi.history()
            } catch (e: Exception) {
                null
            }
            act.runOnUiThread {
                if (arr == null) {
                    box.addView(Ui.text(act, "Could not load history", 12f, Palette.AMBER))
                    return@runOnUiThread
                }
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optLong("id")
                    val r = Ui.card(act, 10)
                    r.addView(Ui.text(act, "#$id · " + o.optString("note"), 13f, Palette.TEXT, true))
                    r.addView(Ui.text(act, o.optString("created_at").take(16).replace('T', ' ') + " · " + o.optString("admin_email"), 10f, Palette.MUTED))
                    val cfg = o.optJSONObject("config")
                    if (cfg != null && id != Remote.configId) {
                        r.addView(Ui.button(act, "Roll back to #$id", Palette.SURFACE2, Palette.RED_LIGHT) {
                            confirmPublish(cfg, "Rollback to #$id")
                        }, Ui.lp(act, 6, 0))
                    } else if (id == Remote.configId) {
                        r.addView(Ui.text(act, "● LIVE NOW", 11f, Palette.GREEN, true))
                    }
                    box.addView(r, Ui.lp(act, 0, 6))
                }
            }
        }
    }

    private fun loadAudit(box: LinearLayout) {
        AdminApi.touch()
        box.removeAllViews()
        thread {
            val arr = try {
                AdminApi.auditLog()
            } catch (e: Exception) {
                null
            }
            act.runOnUiThread {
                if (arr == null) {
                    box.addView(Ui.text(act, "Could not load log", 12f, Palette.AMBER))
                    return@runOnUiThread
                }
                val sb = StringBuilder()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    sb.append(o.optString("created_at").take(16).replace('T', ' ')).append("  ")
                        .append(o.optString("action")).append("  ").append(o.optString("admin_email")).append('\n')
                }
                box.addView(Ui.text(act, if (sb.isEmpty()) "No entries" else sb.toString(), 11f, Palette.MUTED))
            }
        }
    }

    companion object {
        fun copyDeviceId(c: Context) {
            val cm = c.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("Forthing Device ID", Remote.deviceId()))
            Toast.makeText(c, "Device ID copied", Toast.LENGTH_SHORT).show()
        }
    }
}
