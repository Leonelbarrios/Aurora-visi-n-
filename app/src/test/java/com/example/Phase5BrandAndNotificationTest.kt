package com.example

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.AuroraAccentStyle
import com.example.domain.model.AuroraCornerStyle
import com.example.domain.model.GamingProfile
import com.example.gaming.AuroraEngineMode
import com.example.service.AuroraPlaybackService
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.control.AuroraControlCenterSheet
import com.example.ui.equalizer.FrequencyCurveView
import com.example.ui.glass.AuroraGlassTab
import com.example.ui.glass.GlassCard
import com.example.ui.settings.SettingsCategoryFragment
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase5BrandAndNotificationTest {

    private lateinit var app: AuroraApplication

    @Before
    fun resetState() {
        app = ApplicationProvider.getApplicationContext() as AuroraApplication
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app as Application, AuroraPlaybackService::class.java),
            Binder()
        )
        runBlocking {
            app.preferences.setGamingProfile(GamingProfile.OFF)
            app.preferences.setAccentStyle(AuroraAccentStyle.CYAN)
        }
    }

    @Test
    fun `official branding is strictly AURORA across strings metadata and UI screens`() {
        assertEquals("AURORA", app.getString(R.string.app_name))
        assertFalse(app.getString(R.string.permission_audio_desc).contains("Aurora Music", ignoreCase = true))
        assertFalse(app.getString(R.string.permission_audio_desc).contains("Aurora Media", ignoreCase = true))
        assertTrue(app.getString(R.string.permission_audio_desc).contains("AURORA"))

        // Verify metadata.json and settings.gradle.kts when running inside repo root
        val metadataFile = File("metadata.json").takeIf { it.exists() } ?: File("../metadata.json")
        if (metadataFile.exists()) {
            val raw = metadataFile.readText()
            assertTrue(raw.contains("\"name\": \"AURORA\""))
            assertFalse(raw.contains("Aurora Music Player"))
        }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        assertEquals("AURORA", activity.findViewById<TextView>(R.id.splash_title).text.toString())

        // Verify Control Center differentiates cleanly as in-app AURORA deck
        activity.openControlCenter()
        ShadowLooper.idleMainLooper()
        val ccSheet = activity.supportFragmentManager
            .findFragmentByTag(AuroraControlCenterSheet.TAG) as AuroraControlCenterSheet
        val ccView = ccSheet.requireView()
        assertTrue(ccView.findViewById<View>(R.id.cc_btn_prev).layoutParams.width >= 48)
        assertTrue(ccView.findViewById<View>(R.id.cc_btn_next).layoutParams.width >= 48)
        ccSheet.dismissAllowingStateLoss()

        // Verify About screen displays AURORA 1.0.0 cleanly
        activity.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_ABOUT)
        ShadowLooper.idleMainLooper()
        val aboutFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsCategoryFragment
        val aboutText = aboutFrag.requireView().findViewById<TextView>(R.id.settings_about_hardware).text.toString()
        assertTrue(aboutText.contains("AURORA 1.0.0"))
        assertFalse(aboutText.contains("Aurora Music Player"))

        controller.pause().stop().destroy()
    }

    @Test
    fun `custom adaptive icon and round density mipmaps resolve without webp conflicts`() {
        val launcherDrawable = ContextCompat.getDrawable(app, R.mipmap.ic_launcher)
        val roundDrawable = ContextCompat.getDrawable(app, R.mipmap.ic_launcher_round)
        assertNotNull(launcherDrawable)
        assertNotNull(roundDrawable)
        assertNotNull(ContextCompat.getDrawable(app, R.drawable.ic_aurora_launcher_art))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            assertTrue(launcherDrawable is AdaptiveIconDrawable)
            assertTrue(roundDrawable is AdaptiveIconDrawable)
        }

        val resDir = File("src/main/res").takeIf { it.exists() } ?: File("app/src/main/res")
        if (resDir.exists()) {
            listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi").forEach { density ->
                val dir = File(resDir, "mipmap-$density")
                val sq = File(dir, "ic_launcher.png")
                val rnd = File(dir, "ic_launcher_round.png")
                assertTrue("Missing $sq", sq.exists() && sq.length() > 0L)
                assertTrue("Missing $rnd", rnd.exists() && rnd.length() > 0L)
                assertFalse("Legacy webp should be removed in $density", File(dir, "ic_launcher.webp").exists())
                assertFalse("Legacy round webp should be removed in $density", File(dir, "ic_launcher_round.webp").exists())

                val bmp = BitmapFactory.decodeFile(rnd.absolutePath)
                assertNotNull(bmp)
                assertEquals(0, android.graphics.Color.alpha(bmp.getPixel(0, 0)))
                bmp.recycle()
            }
        }
    }

    @Test
    fun `real system media3 notification includes media session controls lockscreen visibility and gaming degradation`() {
        val serviceController = Robolectric.buildService(AuroraPlaybackService::class.java).create()
        val service = serviceController.get()
        ShadowLooper.idleMainLooper()

        // Notification channel properties for Android O+ / Android 11 One UI
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = nm.getNotificationChannel(AuroraPlaybackService.CHANNEL_ID)
            assertNotNull(channel)
            assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
            assertEquals(Notification.VISIBILITY_PUBLIC, channel.lockscreenVisibility)
            assertFalse(channel.canShowBadge())
        }

        val sessionField = AuroraPlaybackService::class.java.getDeclaredField("mediaSession").apply {
            isAccessible = true
        }
        val session = sessionField.get(service) as MediaSession
        val player = session.player

        // Queue 2 real tracks so Previous, Play/Pause, Next commands are all active
        val item1 = MediaItem.Builder()
            .setMediaId("content://media/external/audio/media/501")
            .setUri("content://media/external/audio/media/501")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Northern Lights")
                    .setArtist("Boreal Synth")
                    .setAlbumTitle("Obsidian Glass")
                    .build()
            )
            .build()
        val item2 = MediaItem.Builder()
            .setMediaId("content://media/external/audio/media/502")
            .setUri("content://media/external/audio/media/502")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Polar Drift")
                    .setArtist("Aurora Lab")
                    .build()
            )
            .build()
        player.setMediaItems(listOf(item1, item2))
        player.prepare()
        ShadowLooper.idleMainLooper()

        val providerField = androidx.media3.session.MediaSessionService::class.java
            .getDeclaredField("mediaNotificationProvider").apply { isAccessible = true }
        val provider = providerField.get(service) as MediaNotification.Provider

        // Invoke actual service buildCustomLayout so tests verify the exact 5-action Media3 cap (3 transport + 2 custom)
        val buildLayoutMethod = AuroraPlaybackService::class.java
            .getDeclaredMethod("buildCustomLayout", AuroraApplication::class.java)
            .apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val serviceCustomButtons = buildLayoutMethod.invoke(service, app) as List<CommandButton>
        assertEquals(2, serviceCustomButtons.size)
        assertEquals(AuroraPlaybackService.CMD_TOGGLE_FAVORITE, serviceCustomButtons[0].sessionCommand?.customAction)
        assertEquals(AuroraPlaybackService.CMD_STOP_PLAYBACK, serviceCustomButtons[1].sessionCommand?.customAction)
        val customLayout = ImmutableList.copyOf(serviceCustomButtons)

        var reqSeq = 1
        val testActionFactory = object : MediaNotification.ActionFactory {
            override fun createMediaAction(
                mediaSession: MediaSession,
                icon: IconCompat,
                title: CharSequence,
                command: Int
            ): NotificationCompat.Action {
                val intent = PendingIntent.getService(
                    service,
                    reqSeq++,
                    Intent(service, AuroraPlaybackService::class.java),
                    PendingIntent.FLAG_IMMUTABLE
                )
                return NotificationCompat.Action.Builder(icon, title, intent).build()
            }

            override fun createCustomAction(
                mediaSession: MediaSession,
                icon: IconCompat,
                title: CharSequence,
                customAction: String,
                extras: Bundle
            ): NotificationCompat.Action {
                val intent = PendingIntent.getService(
                    service,
                    reqSeq++,
                    Intent(service, AuroraPlaybackService::class.java).setAction(customAction),
                    PendingIntent.FLAG_IMMUTABLE
                )
                return NotificationCompat.Action.Builder(icon, title, intent).build()
            }

            override fun createCustomActionFromCustomCommandButton(
                mediaSession: MediaSession,
                customCommandButton: CommandButton
            ): NotificationCompat.Action {
                return createCustomAction(
                    mediaSession,
                    IconCompat.createWithResource(service, customCommandButton.iconResId),
                    customCommandButton.displayName,
                    customCommandButton.sessionCommand?.customAction ?: "custom",
                    customCommandButton.extras
                )
            }

            override fun createMediaActionPendingIntent(
                mediaSession: MediaSession,
                command: Long
            ): PendingIntent {
                return PendingIntent.getService(
                    service,
                    reqSeq++,
                    Intent(service, AuroraPlaybackService::class.java),
                    PendingIntent.FLAG_IMMUTABLE
                )
            }
        }

        // 1. Premium Mode notification
        val mediaNotif = provider.createNotification(
            session,
            customLayout,
            testActionFactory
        ) { }
        assertEquals(AuroraPlaybackService.NOTIFICATION_ID, mediaNotif.notificationId)
        val notif = mediaNotif.notification
        assertEquals(Notification.VISIBILITY_PUBLIC, notif.visibility)
        assertEquals("Northern Lights", notif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("Boreal Synth", notif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertEquals("AURORA · Liquid Glass", notif.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString())
        assertTrue(notif.extras.containsKey(Notification.EXTRA_MEDIA_SESSION))
        assertNotNull("Premium notification should attach AURORA musical fallback artwork", notif.getLargeIcon())

        // Verify fallback artwork uses dedicated 192x192 RGB_565 musical emblem (not launcher icon)
        val fallbackMethod = AuroraPlaybackService::class.java.getDeclaredMethod("getOrDecodeFallbackNotificationArtwork").apply {
            isAccessible = true
        }
        val fallbackBmp = fallbackMethod.invoke(service) as? Bitmap
        assertNotNull(fallbackBmp)
        assertEquals(192, fallbackBmp!!.width)
        assertEquals(192, fallbackBmp.height)
        assertEquals(Bitmap.Config.RGB_565, fallbackBmp.config)
        val launcherArtRaw = BitmapFactory.decodeResource(app.resources, R.drawable.ic_aurora_launcher_art)
        if (launcherArtRaw != null) {
            val scaledLauncher = Bitmap.createScaledBitmap(launcherArtRaw, 192, 192, true)
            assertNotEquals(
                "Notification fallback must not reuse launcher icon",
                scaledLauncher.getPixel(96, 96),
                fallbackBmp.getPixel(96, 96)
            )
            scaledLauncher.recycle()
            launcherArtRaw.recycle()
        }

        val actions = notif.actions
        assertNotNull(actions)
        assertTrue("Expected <= 5 total notification actions (got ${actions.size})", actions.size in 4..5)
        assertTrue(
            "Stop action (Detener) must not be truncated by 5-button MediaStyle cap",
            actions.any { it.title?.toString() == service.getString(R.string.notif_action_stop) }
        )
        actions.forEach { assertNotNull(it.actionIntent) }
        val compactIndices = notif.extras.getIntArray(Notification.EXTRA_COMPACT_ACTIONS)
        assertNotNull(compactIndices)
        assertTrue("Expected compact Prev/Play-Pause/Next indices", compactIndices!!.size >= 2)

        // Verify tapping notification PendingIntent opens MainActivity straight to NowPlayingFragment
        val directIntent = Intent(app, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_NOW_PLAYING
            putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true)
        }
        val actCtrl = Robolectric.buildActivity(MainActivity::class.java, directIntent).setup()
        ShadowLooper.idleMainLooper()
        val openedFrag = actCtrl.get().supportFragmentManager.findFragmentById(R.id.fragment_container)
        assertTrue(
            "Tapping playback notification should open NowPlayingFragment directly",
            openedFrag is com.example.ui.player.NowPlayingFragment
        )
        actCtrl.pause().stop().destroy()

        // 2. Gaming Balanced mode updates badge live via MediaNotification.Provider
        app.gamingEngine.syncFromProfile(GamingProfile.BALANCED)
        ShadowLooper.idleMainLooper()
        val balancedNotif = provider.createNotification(
            session,
            customLayout,
            testActionFactory
        ) { }.notification
        assertEquals("AURORA · Equilibrado", balancedNotif.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString())
        assertNotNull("Balanced mode preserves lightweight fallback cover", balancedNotif.getLargeIcon())

        // 3. Gaming Extreme mode strips heavy artwork bitmap & updates header badge
        app.gamingEngine.syncFromProfile(GamingProfile.EXTREME)
        ShadowLooper.idleMainLooper()
        assertEquals(AuroraEngineMode.GAMING_EXTREME, app.gamingEngine.engineSpec.value.mode)
        val extremeNotif = provider.createNotification(
            session,
            customLayout,
            testActionFactory
        ) { }.notification
        assertEquals("AURORA · Gaming", extremeNotif.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString())
        assertNull("Gaming Extreme must strip notification largeIcon to conserve RAM", extremeNotif.getLargeIcon())

        serviceController.destroy()
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun `media button receiver registered personalization propagates and curve view draws safely`() {
        val receivers = app.packageManager.queryBroadcastReceivers(
            Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(app.packageName),
            0
        )
        assertTrue(
            "MediaButtonReceiver should handle MEDIA_BUTTON intents for Bluetooth/headset controls",
            receivers.any { it.activityInfo.name == "androidx.media3.session.MediaButtonReceiver" }
        )

        val beforeVer = AuroraPersonalizationRuntime.personalizationVersion
        val baseline = runBlocking { app.preferences.getSnapshot() }
        AuroraPersonalizationRuntime.syncFromPrefs(baseline.copy(cornerStyle = AuroraCornerStyle.PILL))
        assertTrue(AuroraPersonalizationRuntime.personalizationVersion > beforeVer)

        val card = GlassCard(app)
        val tab = AuroraGlassTab(app)
        AuroraPersonalizationRuntime.syncFromPrefs(baseline.copy(cornerStyle = AuroraCornerStyle.COMPACT))
        card.refreshPersonalization()
        tab.refreshPersonalization()
        assertNotNull(card.background)
        assertNotNull(tab.background)

        val curveView = FrequencyCurveView(app)
        curveView.updateCurve(
            bandLevelsMb = List(10) { (it - 5) * 150 },
            minLevelMb = -1500,
            maxLevelMb = 1500,
            enabled = true
        )
        curveView.layout(0, 0, 320, 140)
        val canvasBitmap = Bitmap.createBitmap(320, 140, Bitmap.Config.ARGB_8888)
        curveView.draw(Canvas(canvasBitmap))
        canvasBitmap.recycle()
    }

    @Test
    fun `notification open NowPlaying handles all 5 stack states without duplicate fragments`() {
        fun buildNotifIntent(): Intent = Intent(app, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_NOW_PLAYING
            putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true)
        }

        // Case 1: MainActivity closed -> opens directly into NowPlayingFragment
        val closedCtrl = Robolectric.buildActivity(MainActivity::class.java, buildNotifIntent()).setup()
        val closedAct = closedCtrl.get()
        ShadowLooper.idleMainLooper()
        assertEquals(1, closedAct.supportFragmentManager.backStackEntryCount)
        assertTrue(
            closedAct.supportFragmentManager.findFragmentById(R.id.fragment_container)
                is com.example.ui.player.NowPlayingFragment
        )
        closedCtrl.pause().stop().destroy()

        // Cases 2..5: MainActivity already open
        val openCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = openCtrl.get()
        try {
            ShadowLooper.idleMainLooper()
            assertEquals(0, activity.supportFragmentManager.backStackEntryCount)

            // Case 2: MainActivity open on Home -> opens NowPlayingFragment cleanly
            openCtrl.newIntent(buildNotifIntent())
            ShadowLooper.idleMainLooper()
            assertEquals(1, activity.supportFragmentManager.backStackEntryCount)
            val firstNpInstance = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
            assertTrue(firstNpInstance is com.example.ui.player.NowPlayingFragment)

            // Case 3: NowPlayingFragment already visible -> does NOT push a duplicate
            openCtrl.newIntent(buildNotifIntent())
            ShadowLooper.idleMainLooper()
            assertEquals(1, activity.supportFragmentManager.backStackEntryCount)
            assertTrue(
                activity.supportFragmentManager.findFragmentById(R.id.fragment_container) === firstNpInstance
            )

            // Case 4: Stack HOME -> NOW_PLAYING -> EQUALIZER -> notification tap pops EQUALIZER and restores SAME NowPlayingFragment
            activity.openEqualizerScreen()
            ShadowLooper.idleMainLooper()
            assertEquals(2, activity.supportFragmentManager.backStackEntryCount)
            assertTrue(
                activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
                    is com.example.ui.equalizer.EqualizerFragment
            )

            openCtrl.newIntent(buildNotifIntent())
            ShadowLooper.idleMainLooper()
            assertEquals(1, activity.supportFragmentManager.backStackEntryCount)
            val restoredTop = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
            assertTrue(restoredTop === firstNpInstance)
            assertTrue(restoredTop!!.isVisible)
            val npCount = activity.supportFragmentManager.fragments.count {
                it is com.example.ui.player.NowPlayingFragment
            }
            assertEquals(1, npCount)

            // Case 5: Repeated notification taps never duplicate NowPlayingFragment
            repeat(3) {
                openCtrl.newIntent(buildNotifIntent())
                ShadowLooper.idleMainLooper()
            }
            assertEquals(1, activity.supportFragmentManager.backStackEntryCount)
            assertEquals(
                1,
                activity.supportFragmentManager.fragments.count { it is com.example.ui.player.NowPlayingFragment }
            )
            assertTrue(
                activity.supportFragmentManager.findFragmentById(R.id.fragment_container) === firstNpInstance
            )
        } finally {
            openCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }
}
