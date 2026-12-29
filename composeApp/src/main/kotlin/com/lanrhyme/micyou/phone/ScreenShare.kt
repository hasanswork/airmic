/*
 * AirMic — a private build based on MicYou.
 * MicYou: Copyright (C) 2026 LanRhyme <https://github.com/MicYou-Dev/MicYou>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 */
package com.lanrhyme.micyou.phone

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.lanrhyme.micyou.R
import com.lanrhyme.micyou.util.Logger

/** Where the PC waits for the picture, and the one-time key that proves it is this phone. */
class ScreenTarget(val address: String, val port: Int, val token: ByteArray, val away: Boolean)

/** Showing the phone's screen on the PC: asked by the PC, allowed here, by Android's own question. */
object ScreenShare {
    const val OFF = 0
    const val ASKING = 1
    const val ON = 2

    private const val TAG = "ScreenShare"
    private const val ASK_CHANNEL = "ScreenAskChannel"
    private const val ASK_ID = 7

    @Volatile
    var state = OFF
        internal set

    internal var target: ScreenTarget? = null
    internal var question: ScreenAskActivity? = null
    internal var sender: ScreenSender? = null

    private var blackout: Blackout? = null
    /** The PC saw only black: this phone puts the cover into the picture too. */
    private var coverFails = false

    /** Turned by the PC; also apps that are upright by themselves. */
    @Volatile
    var landscape = false
        private set

    val dark: Int get() = blackout?.level ?: Blackout.NONE

    /** Black while shown on the PC. Only the mouse's service may cover the whole screen. */
    internal fun updateDark() {
        blackout?.hide()
        blackout = null
        if (state != ON) landscape = false
        if (state != ON || target?.away != true) return
        blackout = MouseService.blackout()?.also { it.show(!coverFails, landscape) }
    }

    fun turn(sideways: Boolean) {
        if (state != ON) return
        landscape = sideways
        blackout?.turn(sideways)
    }

    fun uncover() {
        if (dark != Blackout.BLACK) return
        coverFails = true
        updateDark()
    }

    fun ask(context: Context, to: ScreenTarget) {
        // Already allowed: only the PC's address is new, so there is nothing to ask again.
        sender?.let {
            target = to
            it.redirect(to)
            return
        }
        target = to
        if (state == ASKING && question != null) return
        state = ASKING
        openOrNotify(
            context,
            Intent(context, ScreenAskActivity::class.java),
            "Show this phone's screen on the PC?",
            "Tap to answer"
        )
    }

    fun refresh() {
        sender?.newPicture()
    }

    fun stop(context: Context) {
        clearNotice(context)
        question?.finish()
        sender?.stop()
        if (sender == null) state = OFF
    }

    internal fun refused(context: Context) {
        clearNotice(context)
        if (state == ASKING) {
            state = OFF
            PhoneRemote.note = "refused"
        }
    }

    fun clearNotice(context: Context) = NotificationManagerCompat.from(context).cancel(ASK_ID)

    /**
     * Android lets an app open a page by itself only while it is on screen, or while its
     * accessibility service is on. Otherwise a notification has to be tapped first.
     */
    fun openOrNotify(context: Context, page: Intent, title: String, text: String) {
        page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (PhoneRemote.appVisible || MouseService.isOn || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            context.startActivity(page)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(ASK_CHANNEL, "Questions from the PC", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val open = PendingIntent.getActivity(
            context, ASK_ID, page, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notice = NotificationCompat.Builder(context, ASK_CHANNEL)
            .setSmallIcon(R.drawable.ic_qs_mic)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ASK_ID, notice)
        } catch (e: SecurityException) {
            Logger.w(TAG, "Notifications are off, so the question cannot be shown")
            PhoneRemote.note = "openapp"
        }
    }
}

/** Shows nothing itself: only Android's question whether the screen may be shown. */
class ScreenAskActivity : ComponentActivity() {
    private val question = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { answer ->
        val data = answer.data
        if (answer.resultCode == Activity.RESULT_OK && data != null && ScreenShare.state == ScreenShare.ASKING) {
            ScreenService.start(this, answer.resultCode, data)
        } else {
            ScreenShare.refused(this)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ScreenShare.clearNotice(this)
        if (ScreenShare.state != ScreenShare.ASKING) {
            finish()
            return
        }
        ScreenShare.question = this
        if (savedInstanceState != null) return
        val manager = getSystemService(MediaProjectionManager::class.java)
        // The whole screen: one app alone could not be used with the mouse.
        question.launch(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
        )
    }

    override fun onDestroy() {
        if (ScreenShare.question === this) ScreenShare.question = null
        super.onDestroy()
    }
}

/** Runs while the screen is shown; Android requires its notification. */
class ScreenService : Service() {
    private var projection: MediaProjection? = null
    private var screenLock: PowerManager.WakeLock? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            ScreenShare.stop(this)
            if (ScreenShare.sender == null) end()
            return START_NOT_STICKY
        }
        val target = ScreenShare.target
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (target == null || data == null || projection != null) return START_NOT_STICKY
        try {
            showNotice()
            val allowed = checkNotNull(
                getSystemService(MediaProjectionManager::class.java)
                    .getMediaProjection(intent.getIntExtra(EXTRA_CODE, 0), data)
            )
            projection = allowed
            allowed.registerCallback(object : MediaProjection.Callback() {
                // Stopped from Android's own sign, or by locking the phone (Android 15 and later).
                override fun onStop() {
                    ScreenShare.sender?.stop()
                }
            }, main)
            keepScreenOn()
            val sender = ScreenSender(this, allowed, target) { main.post { end() } }
            ScreenShare.sender = sender
            ScreenShare.state = ScreenShare.ON
            PhoneClipboard.begin()
            ScreenShare.updateDark()
            sender.start()
        } catch (e: Exception) {
            Logger.e("ScreenService", "The screen cannot be shown", e)
            PhoneRemote.note = "failed"
            end()
        }
        return START_NOT_STICKY
    }

    private fun showNotice() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Screen on the PC", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stop = PendingIntent.getService(
            this, 2, Intent(this, ScreenService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notice = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_qs_mic)
            .setContentTitle("This phone's screen is on the PC")
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(0, "Stop showing", stop)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(ID, notice)
        }
    }

    /** A sleeping screen has no picture to show, and on Android 15 its lock ends the sharing. */
    private fun keepScreenOn() {
        @Suppress("DEPRECATION")
        screenLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "$packageName:screen-on-pc")
            .apply { setReferenceCounted(false); acquire() }
    }

    private fun end() {
        ScreenShare.sender = null
        ScreenShare.state = ScreenShare.OFF
        ScreenShare.updateDark()
        projection?.stop()
        projection = null
        screenLock?.let { if (it.isHeld) it.release() }
        screenLock = null
        @Suppress("DEPRECATION")
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        ScreenShare.sender?.stop()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "ScreenServiceChannel"
        private const val ID = 8
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val ACTION_STOP = "STOP_SHOWING"

        fun start(context: Context, code: Int, data: Intent) {
            val intent = Intent(context, ScreenService::class.java)
                .putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
