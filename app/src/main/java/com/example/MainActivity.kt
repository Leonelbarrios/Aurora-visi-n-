package com.example

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.core.PermissionHelper
import com.example.databinding.ActivityMainBinding
import com.example.domain.model.AuroraAccentStyle
import com.example.domain.model.AuroraBackdropStyle
import com.example.domain.model.AuroraSplashStyle
import com.example.domain.model.ThemePreference
import com.example.domain.model.VideoItem
import com.example.gaming.AuroraEngineMode
import com.example.gaming.GamingEngineSpec
import com.example.preferences.AuroraPrefsSnapshot
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.common.AuroraThemeColors
import com.example.ui.common.ArtworkBinder
import com.example.ui.control.AuroraControlCenterSheet
import com.example.ui.equalizer.EqualizerFragment
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.home.HomeFragment
import com.example.ui.library.LibraryFragment
import com.example.ui.lyrics.LyricsFragment
import com.example.ui.personalization.PersonalizationFragment
import com.example.ui.player.NowPlayingFragment
import com.example.ui.playlists.PlaylistDetailFragment
import com.example.ui.playlists.PlaylistsFragment
import com.example.ui.search.SearchFragment
import com.example.ui.settings.SettingsCategoryFragment
import com.example.ui.settings.SettingsFragment
import com.example.ui.splash.AuroraSplashController
import com.example.ui.stats.MusicStatsFragment
import com.example.ui.video.VideoCollectionDetailFragment
import com.example.ui.video.VideoPlayerActivity
import com.example.ui.video.VideosFragment
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import kotlin.math.abs

class MainActivity : AppCompatActivity(), AuroraHostNavigator {

    private enum class TopTab {
        HOME, LIBRARY, VIDEOS, PLAYLISTS, SEARCH
    }

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels {
        object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                return MainViewModel(application) as T
            }
        }
    }

    private var currentTab: TopTab = TopTab.HOME
    private var appliedTheme: ThemePreference? = null
    private var appliedThemePreset: com.example.domain.model.AuroraThemePreset? = null
    private var appliedAccent: AuroraAccentStyle? = null
    private var sysBarsTop: Int = 0
    private var sysBarsBottom: Int = 0
    private var lastIsFullScreen: Boolean = false
    private var lastMiniRenderKey: String? = null
    private var lastMiniTrackUri: String? = null
    private var lastMiniPaletteKey: String? = null
    private var lastShownErrorMessage: String? = null
    private var miniPaletteJob: kotlinx.coroutines.Job? = null
    private var miniTransitionAnimator: ValueAnimator? = null
    private val splashController = AuroraSplashController()
    private var pendingOpenVideoJob: kotlinx.coroutines.Job? = null
    private var pendingVideoSafRegrantExpectedUri: String? = null
    private val tabBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (supportFragmentManager.backStackEntryCount == 0 && currentTab != TopTab.HOME) {
                selectTopTab(TopTab.HOME)
            }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onAudioPermissionResult(granted)
        if (granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private val videoPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onVideoPermissionResult(granted)
    }

    private val safFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.addSafFolder(uri)
        }
    }

    private val videoSafFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val expectedTree = pendingVideoSafRegrantExpectedUri
        if (uri != null) {
            if (!expectedTree.isNullOrBlank()) {
                lifecycleScope.launch {
                    val outcome = viewModel.regrantVideoSafFolderResult(expectedTree, uri)
                    if (outcome is com.example.core.SafRegrantOutcome.Recovered) {
                        pendingVideoSafRegrantExpectedUri = null
                    }
                }
            } else {
                viewModel.addVideoSafFolder(uri)
            }
        } else {
            pendingVideoSafRegrantExpectedUri = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val initialPrefs = viewModel.prefs.value
        AuroraPersonalizationRuntime.syncFromPrefs(initialPrefs)
        appliedTheme = initialPrefs.themePreference
        appliedThemePreset = initialPrefs.themePreset
        appliedAccent = initialPrefs.accentStyle
        val styleRes = com.example.ui.common.AuroraThemeResolver.applyThemeToActivity(
            activity = this,
            themePreference = initialPrefs.themePreference,
            themePreset = initialPrefs.themePreset,
            accentStyle = initialPrefs.accentStyle
        )
        val isLightTheme = com.example.ui.common.AuroraThemeResolver.isLightStyle(styleRes)

        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLightTheme
            isAppearanceLightNavigationBars = isLightTheme
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupInsetsAndResponsiveChrome()
        setupNavigationClicks()
        setupMiniPlayer()
        applyVisualChrome(initialPrefs, viewModel.engineSpec.value)

        onBackPressedDispatcher.addCallback(this, tabBackCallback)

        supportFragmentManager.addOnBackStackChangedListener {
            syncOverlayChromeVisibility()
        }

        if (savedInstanceState != null) {
            savedInstanceState.getString(STATE_CURRENT_TAB)?.let { saved ->
                runCatching { TopTab.valueOf(saved) }.getOrNull()?.let { currentTab = it }
            }
            pendingVideoSafRegrantExpectedUri = savedInstanceState.getString(STATE_PENDING_SAF_REGRANT_URI)
            updateNavHighlights()
            syncOverlayChromeVisibility()
            if (shouldOpenNowPlayingFromIntent(intent)) {
                splashController.cancel(binding.splashOverlay)
                binding.splashOverlay.visibility = View.GONE
                openNowPlayingScreen()
            }
        } else {
            selectTopTab(TopTab.HOME)
            if (shouldOpenNowPlayingFromIntent(intent)) {
                hasPlayedLaunchSplash = true
                binding.splashOverlay.visibility = View.GONE
                openNowPlayingScreen()
            } else if (!hasPlayedLaunchSplash) {
                hasPlayedLaunchSplash = true
                splashController.start(
                    overlay = binding.splashOverlay,
                    logoCard = binding.splashLogoCard,
                    outerHalo = binding.splashHaloOuter,
                    innerHalo = binding.splashHaloInner,
                    titleView = binding.splashTitle,
                    subtitleView = binding.splashSubtitle,
                    bars = listOf(binding.splashBar1, binding.splashBar2, binding.splashBar3),
                    mode = viewModel.engineSpec.value.mode,
                    splashStyle = initialPrefs.splashStyle,
                    cosmicCanvas = binding.splashCosmicCanvas,
                    hintView = binding.splashHint,
                    onComplete = { }
                )
            }
        }

        observeAppState()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (shouldOpenNowPlayingFromIntent(intent)) {
            splashController.cancel(binding.splashOverlay)
            binding.splashOverlay.visibility = View.GONE
            openNowPlayingScreen()
        }
    }

    private fun shouldOpenNowPlayingFromIntent(source: Intent?): Boolean {
        if (source == null) return false
        return source.action == ACTION_OPEN_NOW_PLAYING ||
            source.getBooleanExtra(EXTRA_OPEN_NOW_PLAYING, false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CURRENT_TAB, currentTab.name)
        if (!pendingVideoSafRegrantExpectedUri.isNullOrBlank()) {
            outState.putString(STATE_PENDING_SAF_REGRANT_URI, pendingVideoSafRegrantExpectedUri)
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onForeground()
    }

    override fun onStop() {
        super.onStop()
        cancelMiniPlayerMotion()
        viewModel.onBackground()
    }

    override fun onDestroy() {
        cancelMiniPlayerMotion()
        if (::binding.isInitialized) {
            splashController.cancel(binding.splashOverlay)
        }
        super.onDestroy()
    }

    private fun cancelMiniPlayerMotion() {
        miniPaletteJob?.cancel()
        miniPaletteJob = null
        miniTransitionAnimator?.cancel()
        miniTransitionAnimator = null
        if (::binding.isInitialized) {
            binding.miniPlayerCard.animate().cancel()
            binding.miniPlayerCard.alpha = 1f
            binding.miniPlayerCard.translationY = 0f
            binding.miniMetaBlock.alpha = 1f
            binding.miniMetaBlock.translationY = 0f
        }
    }

    private fun resolveStyleForTheme(theme: ThemePreference): Int {
        return when (theme) {
            ThemePreference.LIGHT -> R.style.Theme_AuroraMusic_Light
            ThemePreference.DARK -> R.style.Theme_AuroraMusic
            ThemePreference.SYSTEM -> {
                val nightFlags = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                if (nightFlags == Configuration.UI_MODE_NIGHT_YES) R.style.Theme_AuroraMusic
                else R.style.Theme_AuroraMusic_Light
            }
        }
    }

    private fun resolveAccentOverlay(accent: AuroraAccentStyle, isLight: Boolean): Int? {
        return when (accent) {
            AuroraAccentStyle.CYAN -> null
            AuroraAccentStyle.EMERALD -> if (isLight) {
                R.style.ThemeOverlay_Aurora_Accent_Emerald_Light
            } else {
                R.style.ThemeOverlay_Aurora_Accent_Emerald
            }
            AuroraAccentStyle.VIOLET -> if (isLight) {
                R.style.ThemeOverlay_Aurora_Accent_Violet_Light
            } else {
                R.style.ThemeOverlay_Aurora_Accent_Violet
            }
            AuroraAccentStyle.CORAL -> if (isLight) {
                R.style.ThemeOverlay_Aurora_Accent_Coral_Light
            } else {
                R.style.ThemeOverlay_Aurora_Accent_Coral
            }
            AuroraAccentStyle.GOLD -> if (isLight) {
                R.style.ThemeOverlay_Aurora_Accent_Gold_Light
            } else {
                R.style.ThemeOverlay_Aurora_Accent_Gold
            }
        }
    }

    private fun setupInsetsAndResponsiveChrome() {
        val isWideTablet = resources.configuration.screenWidthDp >= 840
        binding.navRailContainer.visibility = if (isWideTablet) View.VISIBLE else View.GONE
        binding.glassNavBar.visibility = if (isWideTablet) View.GONE else View.VISIBLE

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            sysBarsTop = sysBars.top
            sysBarsBottom = sysBars.bottom
            binding.fragmentContainer.setPadding(0, sysBarsTop, 0, if (lastIsFullScreen) sysBarsBottom else 0)
            binding.bottomChromeContainer.setPadding(
                ArtworkBinder.dp(this, 14),
                0,
                ArtworkBinder.dp(this, 14),
                sysBarsBottom + ArtworkBinder.dp(this, 10)
            )
            insets
        }

        binding.bottomChromeContainer.addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
            if (v.visibility == View.VISIBLE) {
                val measuredHeight = (bottom - top).coerceAtLeast(0)
                if (measuredHeight > 0) {
                    viewModel.updateBottomChromeInset(measuredHeight + ArtworkBinder.dp(this, 8))
                }
            }
        }
    }

    private fun setupNavigationClicks() {
        binding.navHome.setOnClickListener { selectTopTab(TopTab.HOME) }
        binding.navLibrary.setOnClickListener { selectTopTab(TopTab.LIBRARY) }
        binding.navVideos.setOnClickListener { selectTopTab(TopTab.VIDEOS) }
        binding.navPlaylists.setOnClickListener { selectTopTab(TopTab.PLAYLISTS) }
        binding.navSearch.setOnClickListener { selectTopTab(TopTab.SEARCH) }

        binding.railHome.setOnClickListener { selectTopTab(TopTab.HOME) }
        binding.railLibrary.setOnClickListener { selectTopTab(TopTab.LIBRARY) }
        binding.railVideos.setOnClickListener { selectTopTab(TopTab.VIDEOS) }
        binding.railPlaylists.setOnClickListener { selectTopTab(TopTab.PLAYLISTS) }
        binding.railSearch.setOnClickListener { selectTopTab(TopTab.SEARCH) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupMiniPlayer() {
        binding.miniFavorite.setOnClickListener {
            val uri = viewModel.playbackState.value.currentTrack?.contentUri ?: return@setOnClickListener
            viewModel.toggleFavorite(uri)
        }
        binding.miniPlayPause.setOnClickListener { viewModel.togglePlayPauseOrStart() }
        binding.miniNext.setOnClickListener { viewModel.nextTrack() }
        binding.miniPlayerCard.setOnClickListener { openNowPlayingScreen() }

        var swipeHandled = false
        val detector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean {
                    swipeHandled = false
                    return false
                }

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    val start = e1 ?: return false
                    val dx = e2.x - start.x
                    val dy = e2.y - start.y
                    if (abs(dx) > abs(dy) && abs(dx) > 80f) {
                        swipeHandled = true
                        if (dx < 0) viewModel.nextTrack() else viewModel.previousTrack()
                        return true
                    }
                    return false
                }
            }
        )
        binding.miniPlayerCard.setOnTouchListener { v, event ->
            val consumed = detector.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP && swipeHandled) {
                swipeHandled = false
                v.isPressed = false
                true
            } else {
                consumed
            }
        }
    }

    /**
     * Switches between the 4 primary tabs while preserving Fragment instances & scroll state via show/hide.
     */
    private fun selectTopTab(
        tab: TopTab,
        libraryInitialTab: String? = null,
        libraryGroupFilter: String? = null,
        libraryAlbumId: Long? = null,
        collectionsShowVideo: Boolean? = null
    ) {
        currentTab = tab
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }

        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
        if (viewModel.engineSpec.value.animationsEnabled) {
            tx.setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
        }

        TopTab.entries.forEach { other ->
            if (other != tab) {
                fm.findFragmentByTag(other.name)?.let { frag ->
                    if (!frag.isHidden) tx.hide(frag)
                }
            }
        }

        var target = fm.findFragmentByTag(tab.name)
        if (target == null) {
            target = when (tab) {
                TopTab.HOME -> HomeFragment()
                TopTab.LIBRARY -> LibraryFragment.newInstance(libraryInitialTab, libraryGroupFilter, libraryAlbumId)
                TopTab.VIDEOS -> VideosFragment()
                TopTab.PLAYLISTS -> PlaylistsFragment.newInstance(collectionsShowVideo ?: false)
                TopTab.SEARCH -> SearchFragment()
            }
            tx.add(R.id.fragment_container, target, tab.name)
        } else {
            tx.show(target)
            if (tab == TopTab.LIBRARY && libraryInitialTab != null && target is LibraryFragment) {
                target.selectExternalTab(libraryInitialTab, libraryGroupFilter, libraryAlbumId)
            } else if (tab == TopTab.PLAYLISTS && collectionsShowVideo != null && target is PlaylistsFragment) {
                target.selectCollectionsTab(collectionsShowVideo)
            }
        }

        tx.commitNowAllowingStateLoss()
        updateNavHighlights()
        syncOverlayChromeVisibility()
    }

    private fun openSecondaryScreen(fragment: Fragment, tag: String) {
        val fm = supportFragmentManager
        fm.executePendingTransactions()
        val topVisible = fm.findFragmentById(R.id.fragment_container)
        val topBackStackName = if (fm.backStackEntryCount > 0) {
            fm.getBackStackEntryAt(fm.backStackEntryCount - 1).name
        } else null
        if ((topVisible?.tag == tag && topVisible.isVisible) || topBackStackName == tag) {
            return
        }
        val tx = fm.beginTransaction()
        if (viewModel.engineSpec.value.animationsEnabled) {
            tx.setCustomAnimations(
                android.R.anim.fade_in,
                android.R.anim.fade_out,
                android.R.anim.fade_in,
                android.R.anim.fade_out
            )
        }
        // Hide current visible primary tab or top secondary fragment so backstack overlays cleanly without overlapping touch targets
        fm.findFragmentByTag(currentTab.name)?.let { if (!it.isHidden) tx.hide(it) }
        topVisible?.let { if (!it.isHidden) tx.hide(it) }
        tx.add(R.id.fragment_container, fragment, tag)
            .addToBackStack(tag)
            .commit()
    }

    private fun updateNavHighlights() {
        val activeColor = AuroraThemeColors.resolve(this, R.attr.auroraColorAccent, R.color.aurora_ice_cyan)
        val activeTextColor = AuroraThemeColors.resolve(this, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        val mutedColor = AuroraThemeColors.resolve(this, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)

        fun styleTab(
            isSelected: Boolean,
            container: View,
            icon: ImageView,
            label: TextView,
            railBtn: ImageView
        ) {
            container.setBackgroundResource(
                if (isSelected) R.drawable.bg_pill_active else R.drawable.bg_nav_tab_idle
            )
            icon.setColorFilter(if (isSelected) activeColor else mutedColor)
            label.setTextColor(if (isSelected) activeTextColor else mutedColor)
            railBtn.setColorFilter(if (isSelected) activeColor else mutedColor)
        }

        styleTab(currentTab == TopTab.HOME, binding.navHome, binding.navHomeIcon, binding.navHomeLabel, binding.railHome)
        styleTab(currentTab == TopTab.LIBRARY, binding.navLibrary, binding.navLibraryIcon, binding.navLibraryLabel, binding.railLibrary)
        styleTab(currentTab == TopTab.VIDEOS, binding.navVideos, binding.navVideosIcon, binding.navVideosLabel, binding.railVideos)
        styleTab(currentTab == TopTab.PLAYLISTS, binding.navPlaylists, binding.navPlaylistsIcon, binding.navPlaylistsLabel, binding.railPlaylists)
        styleTab(currentTab == TopTab.SEARCH, binding.navSearch, binding.navSearchIcon, binding.navSearchLabel, binding.railSearch)
    }

    private fun syncOverlayChromeVisibility() {
        val hasBackStack = supportFragmentManager.backStackEntryCount > 0
        val current = supportFragmentManager.findFragmentById(R.id.fragment_container)
        val isFullScreen = hasBackStack ||
            current is NowPlayingFragment ||
            current is EqualizerFragment ||
            current is LyricsFragment ||
            current is MusicStatsFragment ||
            current is SettingsFragment ||
            current is SettingsCategoryFragment ||
            current is PersonalizationFragment
        val isWideTablet = resources.configuration.screenWidthDp >= 840
        lastIsFullScreen = isFullScreen

        binding.fragmentContainer.setPadding(0, sysBarsTop, 0, if (isFullScreen) sysBarsBottom else 0)
        binding.bottomChromeContainer.visibility = if (isFullScreen) View.GONE else View.VISIBLE
        binding.navRailContainer.visibility = if (!isFullScreen && isWideTablet) View.VISIBLE else View.GONE
        binding.glassNavBar.visibility = if (!isFullScreen && !isWideTablet) View.VISIBLE else View.GONE
        tabBackCallback.isEnabled = !hasBackStack && currentTab != TopTab.HOME
        updateMiniPlayerVisibility(isFullScreen)
    }

    private fun updateMiniPlayerVisibility(isFullScreen: Boolean? = null) {
        val full = isFullScreen ?: (supportFragmentManager.backStackEntryCount > 0)
        val pb = viewModel.playbackState.value
        val hasTrack = pb.currentTrack != null
        val shouldShow = !full && hasTrack && (currentTab != TopTab.VIDEOS || pb.isPlaying)
        val wasVisible = binding.miniPlayerCard.visibility == View.VISIBLE
        if (shouldShow && !wasVisible) {
            binding.miniPlayerCard.animate().cancel()
            binding.miniPlayerCard.visibility = View.VISIBLE
            if (viewModel.engineSpec.value.animationsEnabled &&
                AuroraPersonalizationRuntime.areSystemAnimatorsEnabled(this)
            ) {
                val shift = ArtworkBinder.dp(this, 8).toFloat()
                binding.miniPlayerCard.alpha = 0f
                binding.miniPlayerCard.translationY = shift
                binding.miniPlayerCard.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                binding.miniPlayerCard.alpha = 1f
                binding.miniPlayerCard.translationY = 0f
            }
        } else if (!shouldShow && wasVisible) {
            binding.miniPlayerCard.animate().cancel()
            binding.miniPlayerCard.alpha = 1f
            binding.miniPlayerCard.translationY = 0f
            binding.miniPlayerCard.visibility = View.GONE
        }
    }

    private fun applyRootBackdrop(
        mode: AuroraEngineMode = viewModel.engineSpec.value.mode,
        backdrop: AuroraBackdropStyle = viewModel.prefs.value.backdropStyle
    ) {
        if (mode == AuroraEngineMode.GAMING_EXTREME) {
            binding.rootContainer.setBackgroundColor(
                AuroraThemeColors.resolve(
                    this,
                    R.attr.auroraColorCanvas,
                    R.color.aurora_obsidian
                )
            )
            return
        }
        when (backdrop) {
            AuroraBackdropStyle.AURORA_GLOW -> binding.rootContainer.setBackgroundResource(R.drawable.bg_aurora_backdrop)
            AuroraBackdropStyle.DEEP_SPACE -> binding.rootContainer.setBackgroundColor(
                AuroraThemeColors.resolve(
                    this,
                    R.attr.auroraColorCanvas,
                    R.color.aurora_obsidian
                )
            )
            AuroraBackdropStyle.PURE_BLACK -> binding.rootContainer.setBackgroundColor(Color.BLACK)
        }
    }

    private fun applyVisualChrome(prefs: AuroraPrefsSnapshot, spec: GamingEngineSpec) {
        binding.uiBrightnessOverlay.alpha = (1f - prefs.uiBrightness).coerceIn(0f, 0.40f)

        val labelVis = if (prefs.navLabelsVisible) View.VISIBLE else View.GONE
        binding.navHomeLabel.visibility = labelVis
        binding.navLibraryLabel.visibility = labelVis
        binding.navVideosLabel.visibility = labelVis
        binding.navPlaylistsLabel.visibility = labelVis
        binding.navSearchLabel.visibility = labelVis

        binding.miniArtwork.visibility =
            if (prefs.miniArtworkVisible && spec.artworkAllowed) {
                View.VISIBLE
            } else {
                View.GONE
            }
        val compactMini = prefs.miniCompactMode
        val padV = ArtworkBinder.dp(this, if (compactMini) 5 else 8)
        binding.miniPlayerCard.setPadding(
            binding.miniPlayerCard.paddingLeft,
            padV,
            binding.miniPlayerCard.paddingRight,
            padV
        )
        binding.miniArtist.visibility = if (compactMini) View.GONE else View.VISIBLE

        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
        binding.glassNavBar.glassTier = tier
        binding.miniPlayerCard.glassTier = tier
        applyRootBackdrop(spec.mode, prefs.backdropStyle)
        binding.glassNavBar.refreshPersonalization()
        binding.miniPlayerCard.refreshPersonalization()
    }

    private fun observeAppState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.prefs.collect { prefs ->
                        AuroraPersonalizationRuntime.syncFromPrefs(prefs)
                        val themeChanged = appliedTheme != null && appliedTheme != prefs.themePreference
                        val presetChanged = appliedThemePreset != null && appliedThemePreset != prefs.themePreset
                        val accentChanged = appliedAccent != null && appliedAccent != prefs.accentStyle
                        if (themeChanged || presetChanged || accentChanged) {
                            appliedTheme = prefs.themePreference
                            appliedThemePreset = prefs.themePreset
                            appliedAccent = prefs.accentStyle
                            recreate()
                            return@collect
                        }
                        applyVisualChrome(prefs, viewModel.engineSpec.value)
                        val track = viewModel.playbackState.value.currentTrack
                        if (track != null) {
                            updateMiniDynamicAccent(
                                trackUri = track.contentUri,
                                artworkUri = track.artworkUri,
                                allowDynamic = viewModel.engineSpec.value.dynamicArtworkColors &&
                                    prefs.miniArtworkVisible &&
                                    viewModel.engineSpec.value.artworkAllowed
                            )
                        }
                    }
                }

                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        applyRootBackdrop(spec.mode, viewModel.prefs.value.backdropStyle)
                        binding.glassNavBar.glassTier = tier
                        binding.miniPlayerCard.glassTier = tier
                        binding.glassNavBar.refreshPersonalization()
                        binding.miniPlayerCard.refreshPersonalization()
                        binding.miniArtwork.visibility =
                            if (viewModel.prefs.value.miniArtworkVisible && spec.artworkAllowed) {
                                View.VISIBLE
                            } else {
                                View.GONE
                            }
                    }
                }

                launch {
                    viewModel.playbackState.collect { pb ->
                        updateMiniPlayerVisibility()
                        val spec = viewModel.engineSpec.value
                        val allowArt = spec.artworkAllowed
                        val showArt = viewModel.prefs.value.miniArtworkVisible && allowArt
                        binding.miniArtwork.visibility = if (showArt) View.VISIBLE else View.GONE
                        val track = pb.currentTrack
                        if (track != null) {
                            val isFav = track.contentUri in viewModel.favoriteUris.value
                            val renderKey = "${track.contentUri}|${track.artworkUri}|${track.title}|${track.artist}|" +
                                "${pb.isPlaying}|${pb.isBuffering}|${pb.isEnded}|${pb.isServiceConnected}|" +
                                "$isFav|$showArt|${spec.mode}|${spec.dynamicArtworkColors}"
                            if (lastMiniRenderKey != renderKey) {
                                lastMiniRenderKey = renderKey
                                val trackChanged = lastMiniTrackUri != null && lastMiniTrackUri != track.contentUri
                                if (trackChanged &&
                                    AuroraPersonalizationRuntime.effectiveAnimationsEnabled(this@MainActivity, spec.animationsEnabled)
                                ) {
                                    animateMiniTrackSwap()
                                }
                                lastMiniTrackUri = track.contentUri

                                val cleanTitle = sanitizeMiniLabel(track.title)
                                    .ifEmpty { getString(R.string.np_unknown_title) }
                                val cleanArtist = sanitizeMiniLabel(track.artist)
                                    .ifEmpty { getString(R.string.np_unknown_artist) }
                                binding.miniTitle.text = cleanTitle
                                binding.miniArtist.text = when {
                                    !pb.isServiceConnected ->
                                        "${getString(R.string.mini_status_disconnected)} · $cleanArtist"
                                    pb.isBuffering ->
                                        "${getString(R.string.mini_status_buffering)} · $cleanArtist"
                                    pb.isEnded ->
                                        "${getString(R.string.mini_status_ended)} · $cleanArtist"
                                    else -> cleanArtist
                                }
                                binding.miniPlayerCard.contentDescription = "$cleanTitle, $cleanArtist"

                                binding.miniPlayPause.setImageResource(
                                    if (pb.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
                                )
                                binding.miniPlayPause.contentDescription = getString(
                                    if (pb.isPlaying) R.string.np_cd_pause else R.string.np_cd_play
                                )

                                binding.miniFavorite.isSelected = isFav
                                binding.miniFavorite.setImageResource(
                                    if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                                )
                                binding.miniFavorite.contentDescription = getString(
                                    if (isFav) R.string.np_cd_favorite_remove else R.string.np_cd_favorite_add
                                )
                                binding.miniFavorite.setColorFilter(
                                    AuroraThemeColors.resolve(
                                        this@MainActivity,
                                        if (isFav) R.attr.auroraColorAccent else R.attr.auroraColorTextSecondary,
                                        if (isFav) R.color.aurora_ice_cyan else R.color.aurora_muted_silver
                                    )
                                )
                                ArtworkBinder.bind(
                                    imageView = binding.miniArtwork,
                                    trackUri = track.contentUri,
                                    artworkUri = track.artworkUri,
                                    artworkCache = viewModel.artworkCache,
                                    allowArtwork = showArt,
                                    targetPx = MINI_ARTWORK_PX
                                )
                                updateMiniDynamicAccent(
                                    trackUri = track.contentUri,
                                    artworkUri = track.artworkUri,
                                    allowDynamic = spec.dynamicArtworkColors && showArt
                                )
                            }
                            binding.miniProgress.progress = if (pb.durationMs > 0L) {
                                ((pb.positionMs.coerceIn(0L, pb.durationMs) * 1000L) / pb.durationMs)
                                    .toInt().coerceIn(0, 1000)
                            } else {
                                0
                            }
                        } else {
                            lastMiniRenderKey = null
                            lastMiniTrackUri = null
                            lastMiniPaletteKey = null
                            resetMiniDynamicAccent()
                        }

                        val errMsg = pb.errorMessage
                        if (errMsg.isNullOrBlank()) {
                            lastShownErrorMessage = null
                        } else if (errMsg != lastShownErrorMessage) {
                            lastShownErrorMessage = errMsg
                            val topFrag = supportFragmentManager.findFragmentById(R.id.fragment_container)
                            if (topFrag !is NowPlayingFragment) {
                                Snackbar.make(binding.rootContainer, errMsg, Snackbar.LENGTH_SHORT).show()
                            }
                        }
                    }
                }

                launch {
                    viewModel.favoriteUris.collect { favs ->
                        val track = viewModel.playbackState.value.currentTrack ?: return@collect
                        val isFav = track.contentUri in favs
                        binding.miniFavorite.isSelected = isFav
                        binding.miniFavorite.setImageResource(
                            if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                        )
                        binding.miniFavorite.contentDescription = getString(
                            if (isFav) R.string.np_cd_favorite_remove else R.string.np_cd_favorite_add
                        )
                        binding.miniFavorite.setColorFilter(
                            AuroraThemeColors.resolve(
                                this@MainActivity,
                                if (isFav) R.attr.auroraColorAccent else R.attr.auroraColorTextSecondary,
                                if (isFav) R.color.aurora_ice_cyan else R.color.aurora_muted_silver
                            )
                        )
                    }
                }

                launch {
                    viewModel.currentLyrics.collect { doc ->
                        val showIndicator = !doc.isEmpty &&
                            viewModel.engineSpec.value.mode != AuroraEngineMode.GAMING_EXTREME
                        binding.miniLyricsIndicator.visibility = if (showIndicator) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    viewModel.safStatusMessage.collect { msg ->
                        Snackbar.make(binding.rootContainer, msg, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun requestAudioPermission() {
        audioPermissionLauncher.launch(PermissionHelper.requiredAudioPermission())
    }

    override fun requestVideoPermission() {
        videoPermissionLauncher.launch(PermissionHelper.requiredVideoPermission())
    }

    override fun launchSafFolderPicker() {
        safFolderLauncher.launch(null)
    }

    override fun launchVideoSafFolderPicker(expectedTreeUri: String?) {
        pendingVideoSafRegrantExpectedUri = expectedTreeUri
        val initialUri = expectedTreeUri?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { raw.toUri() }.getOrNull()
        }
        videoSafFolderLauncher.launch(initialUri)
    }

    override fun openLibraryScreen() {
        selectTopTab(TopTab.LIBRARY)
    }

    override fun openVideosScreen() {
        selectTopTab(TopTab.VIDEOS)
    }

    override fun openLibraryFolders() {
        selectTopTab(TopTab.LIBRARY, libraryInitialTab = LibraryFragment.ARG_TAB_FOLDERS)
    }

    override fun openLibraryFavorites() {
        selectTopTab(TopTab.LIBRARY, libraryInitialTab = LibraryFragment.ARG_TAB_FAVORITES)
    }

    override fun openLibraryAlbums() {
        selectTopTab(TopTab.LIBRARY, libraryInitialTab = LibraryFragment.ARG_TAB_ALBUMS)
    }

    override fun openLibraryArtists() {
        selectTopTab(TopTab.LIBRARY, libraryInitialTab = LibraryFragment.ARG_TAB_ARTISTS)
    }

    override fun openLibraryAlbumGroup(albumName: String, albumId: Long?) {
        selectTopTab(
            TopTab.LIBRARY,
            libraryInitialTab = LibraryFragment.ARG_TAB_ALBUMS,
            libraryGroupFilter = albumName,
            libraryAlbumId = albumId
        )
    }

    override fun openLibraryArtistGroup(artistName: String) {
        selectTopTab(
            TopTab.LIBRARY,
            libraryInitialTab = LibraryFragment.ARG_TAB_ARTISTS,
            libraryGroupFilter = artistName
        )
    }

    override fun openPlaylistsScreen() {
        selectTopTab(TopTab.PLAYLISTS, collectionsShowVideo = false)
    }

    override fun openCollectionsVideosTab() {
        selectTopTab(TopTab.PLAYLISTS, collectionsShowVideo = true)
    }

    override fun openSearchScreen() {
        selectTopTab(TopTab.SEARCH)
    }

    override fun openSettingsScreen() {
        openSecondaryScreen(SettingsFragment(), "SETTINGS")
    }

    override fun openSettingsCategoryScreen(categoryKey: String) {
        openSecondaryScreen(SettingsCategoryFragment.newInstance(categoryKey), "SETTINGS_$categoryKey")
    }

    override fun openPersonalizationScreen() {
        openSecondaryScreen(PersonalizationFragment(), "PERSONALIZATION")
    }

    override fun replayCosmicSplash() {
        splashController.cancel(binding.splashOverlay)
        splashController.start(
            overlay = binding.splashOverlay,
            logoCard = binding.splashLogoCard,
            outerHalo = binding.splashHaloOuter,
            innerHalo = binding.splashHaloInner,
            titleView = binding.splashTitle,
            subtitleView = binding.splashSubtitle,
            bars = listOf(binding.splashBar1, binding.splashBar2, binding.splashBar3),
            mode = AuroraEngineMode.PREMIUM_MODE,
            splashStyle = AuroraSplashStyle.COSMIC_AURORA,
            cosmicCanvas = binding.splashCosmicCanvas,
            hintView = binding.splashHint,
            onComplete = { }
        )
    }

    override fun openControlCenter() {
        if (supportFragmentManager.findFragmentByTag(AuroraControlCenterSheet.TAG) == null) {
            AuroraControlCenterSheet().show(supportFragmentManager, AuroraControlCenterSheet.TAG)
        }
    }

    override fun openNowPlayingScreen() {
        val fm = supportFragmentManager
        fm.executePendingTransactions()
        (fm.findFragmentByTag(AuroraControlCenterSheet.TAG) as? androidx.fragment.app.DialogFragment)
            ?.dismissAllowingStateLoss()

        val existingInBackStack = (0 until fm.backStackEntryCount).any { idx ->
            fm.getBackStackEntryAt(idx).name == TAG_NOW_PLAYING
        }
        val topVisible = fm.findFragmentById(R.id.fragment_container)
        if (existingInBackStack) {
            if (topVisible?.tag == TAG_NOW_PLAYING && topVisible.isVisible) {
                return
            }
            fm.popBackStackImmediate(TAG_NOW_PLAYING, 0)
            fm.executePendingTransactions()
            fm.findFragmentByTag(TAG_NOW_PLAYING)?.let { existing ->
                if (existing.isHidden) {
                    fm.beginTransaction().show(existing).commitNowAllowingStateLoss()
                }
            }
            syncOverlayChromeVisibility()
            return
        }

        if (topVisible?.tag == TAG_NOW_PLAYING && topVisible.isVisible) {
            return
        }
        openSecondaryScreen(NowPlayingFragment(), TAG_NOW_PLAYING)
    }

    override fun openEqualizerScreen() {
        openSecondaryScreen(EqualizerFragment(), "EQUALIZER")
    }

    override fun openLyricsScreen() {
        openSecondaryScreen(LyricsFragment(), LyricsFragment.TAG)
    }

    override fun openMusicStatsScreen() {
        openSecondaryScreen(MusicStatsFragment(), MusicStatsFragment.TAG)
    }

    override fun openPlaylistDetailScreen(playlistId: Long) {
        openSecondaryScreen(PlaylistDetailFragment.newInstance(playlistId), "PLAYLIST_DETAIL")
    }

    override fun openVideoCollectionDetailScreen(collectionId: Long) {
        openSecondaryScreen(
            VideoCollectionDetailFragment.newInstance(collectionId),
            "VIDEO_COLLECTION_DETAIL"
        )
    }

    override fun openVideoPlayer(
        video: VideoItem,
        startFromBeginning: Boolean,
        queue: List<VideoItem>,
        startIndex: Int
    ) {
        val resolvedQueue = queue.ifEmpty { viewModel.filteredVideos.value }
            .ifEmpty { listOf(video) }
        val resolvedStartIndex = when {
            startIndex in resolvedQueue.indices && resolvedQueue[startIndex].contentUri == video.contentUri -> startIndex
            else -> {
                val byRef = resolvedQueue.indexOfFirst { it === video }
                if (byRef >= 0) byRef
                else resolvedQueue.indexOfFirst { it.contentUri == video.contentUri }.coerceAtLeast(0)
            }
        }
        val uris = resolvedQueue.map { it.contentUri }
        val app = application as AuroraApplication

        pendingOpenVideoJob?.cancel()
        pendingOpenVideoJob = lifecycleScope.launch {
            val result = app.videoRepository.registerPlaybackQueueDurable(
                queueUris = uris,
                startIndex = resolvedStartIndex,
                activeVideoUri = video.contentUri
            )
            result.onSuccess { sessionId ->
                if (!isFinishing && !isDestroyed) {
                    startActivity(
                        VideoPlayerActivity.createIntent(
                            context = this@MainActivity,
                            video = video,
                            startFromBeginning = startFromBeginning,
                            queueSessionId = sessionId,
                            startIndex = resolvedStartIndex
                        )
                    )
                }
            }.onFailure {
                if (!isFinishing && !isDestroyed) {
                    Snackbar.make(
                        binding.rootContainer,
                        "No se pudo guardar la cola de reproducción. Inténtalo de nuevo.",
                        Snackbar.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun sanitizeMiniLabel(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.replace(Regex("[\\p{Cntrl}&&[^\n\t]]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun animateMiniTrackSwap() {
        miniTransitionAnimator?.cancel()
        val shiftPx = ArtworkBinder.dp(this, 6).toFloat()
        binding.miniMetaBlock.alpha = 0.72f
        binding.miniMetaBlock.translationY = shiftPx
        miniTransitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 170L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                binding.miniMetaBlock.alpha = 0.72f + (0.28f * f)
                binding.miniMetaBlock.translationY = shiftPx * (1f - f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    binding.miniMetaBlock.alpha = 1f
                    binding.miniMetaBlock.translationY = 0f
                }
            })
            start()
        }
    }

    private fun updateMiniDynamicAccent(trackUri: String, artworkUri: String?, allowDynamic: Boolean) {
        val prefs = viewModel.prefs.value
        val colorMode = prefs.dynamicColorMode
        if (!allowDynamic ||
            colorMode == com.example.domain.model.DynamicColorMode.DISABLED ||
            colorMode == com.example.domain.model.DynamicColorMode.THEME_ACCENT
        ) {
            lastMiniPaletteKey = null
            resetMiniDynamicAccent()
            return
        }
        if (colorMode == com.example.domain.model.DynamicColorMode.MANUAL_ACCENT) {
            val manual = prefs.manualAccentArgb
            if (manual == null) {
                lastMiniPaletteKey = null
                resetMiniDynamicAccent()
                return
            }
            val palKey = "manual|$manual"
            if (lastMiniPaletteKey == palKey) return
            lastMiniPaletteKey = palKey
            val canvas = AuroraThemeColors.resolve(this, R.attr.auroraColorCanvas, R.color.aurora_obsidian)
            val textPrimary = AuroraThemeColors.resolve(this, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
            val textSecondary = AuroraThemeColors.resolve(this, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
            val palette = com.example.ui.common.AuroraArtworkPalette.buildManualAccentPalette(
                manualAccent = manual,
                isLightTheme = ColorUtils.calculateLuminance(canvas) > 0.5,
                canvasColor = canvas,
                textPrimaryColor = textPrimary,
                textSecondaryColor = textSecondary
            )
            applyMiniPalette(palette)
            return
        }
        val palKey = "$trackUri|$artworkUri"
        if (lastMiniPaletteKey == palKey) return
        lastMiniPaletteKey = palKey

        miniPaletteJob?.cancel()
        miniPaletteJob = lifecycleScope.launch {
            val bitmap = viewModel.artworkCache.peekCachedBitmap(trackUri, artworkUri)
                ?: viewModel.artworkCache.loadThumbnail(trackUri, artworkUri, MINI_ARTWORK_PX)
            if (isFinishing || isDestroyed || lastMiniPaletteKey != palKey) return@launch
            if (bitmap == null || bitmap.isRecycled) {
                resetMiniDynamicAccent()
                return@launch
            }
            val canvas = AuroraThemeColors.resolve(this@MainActivity, R.attr.auroraColorCanvas, R.color.aurora_obsidian)
            val textPrimary = AuroraThemeColors.resolve(this@MainActivity, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
            val textSecondary = AuroraThemeColors.resolve(this@MainActivity, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
            val accent = AuroraThemeColors.resolve(this@MainActivity, R.attr.auroraColorAccent, R.color.aurora_electric_blue)
            val palette = viewModel.artworkCache.extractDynamicPalette(
                bitmap = bitmap,
                paletteKey = artworkUri ?: trackUri,
                isLightTheme = ColorUtils.calculateLuminance(canvas) > 0.5,
                canvasColor = canvas,
                textPrimaryColor = textPrimary,
                textSecondaryColor = textSecondary,
                fallbackAccent = accent
            )
            if (isFinishing || isDestroyed || lastMiniPaletteKey != palKey) return@launch
            if (palette.usedFallback) {
                resetMiniDynamicAccent()
            } else {
                applyMiniPalette(palette)
            }
        }
    }

    private fun applyMiniPalette(palette: com.example.ui.common.AuroraDynamicPalette) {
        binding.miniProgress.progressTintList = ColorStateList.valueOf(palette.progressColor)
        val oval = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.controlSurfaceColor)
        }
        binding.miniPlayPause.background = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(palette.onControlColor, 0x3A)),
            oval,
            null
        )
        binding.miniPlayPause.imageTintList = ColorStateList.valueOf(palette.onControlColor)
    }

    private fun resetMiniDynamicAccent() {
        miniPaletteJob?.cancel()
        miniPaletteJob = null
        val accent = AuroraThemeColors.resolve(this, R.attr.auroraColorAccent, R.color.aurora_electric_blue)
        binding.miniProgress.progressTintList = ColorStateList.valueOf(accent)
        binding.miniPlayPause.setBackgroundResource(R.drawable.bg_circle_primary)
        binding.miniPlayPause.imageTintList = ColorStateList.valueOf(
            androidx.core.content.ContextCompat.getColor(this, R.color.aurora_soft_white)
        )
    }

    override fun navigateBack() {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
        } else {
            onBackPressedDispatcher.onBackPressed()
        }
    }

    companion object {
        const val ACTION_OPEN_NOW_PLAYING = "com.example.action.OPEN_NOW_PLAYING"
        const val EXTRA_OPEN_NOW_PLAYING = "extra_open_now_playing"
        private const val MINI_ARTWORK_PX = 120
        private const val TAG_NOW_PLAYING = "NOW_PLAYING"
        private const val STATE_CURRENT_TAB = "aurora_current_tab"
        private const val STATE_PENDING_SAF_REGRANT_URI = "aurora_pending_saf_regrant_uri"
        @Volatile
        private var hasPlayedLaunchSplash = false

        @androidx.annotation.VisibleForTesting
        internal fun resetLaunchSplashForTesting() {
            hasPlayedLaunchSplash = false
        }
    }
}
