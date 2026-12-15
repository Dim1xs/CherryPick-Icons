package com.cosmod.launcherglass.ui

import android.animation.ValueAnimator
import android.content.*
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.Keep
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.AppCompatImageView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import com.cosmod.launcherglass.ui.kbe.SettingsPalette
import com.cosmod.launcherglass.ui.kbe.settingsColorScheme
import com.cosmod.launcherglass.ui.kbe.settingsViewColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.core.widget.doAfterTextChanged
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.SegmentButton
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import com.cosmod.launcherglass.ui.kbe.KbePreferenceView
import com.cosmod.launcherglass.ui.kbe.kbePreference
import com.cosmod.launcherglass.ui.kbe.rememberPopupMaterialBlur
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import io.github.suqi8.coui.kmp.preference.WindowDropdownPreference
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import com.cosmod.launcherglass.ui.kbe.BannerSound
import com.cosmod.launcherglass.ui.kbe.DetailAction
import com.cosmod.launcherglass.ui.kbe.KbeDashboard
import com.cosmod.launcherglass.ui.kbe.KbeDashboardState
import com.cosmod.launcherglass.ui.kbe.KbeDetail
import com.cosmod.launcherglass.ui.kbe.KbeTheme
import com.cosmod.launcherglass.ui.kbe.SnowSurfaces
import com.cosmod.launcherglass.ui.kbe.Snowfall
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.doOnPreDraw
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.transition.TransitionManager
import com.cosmod.launcherglass.BuildConfig
import com.cosmod.launcherglass.R
import com.cosmod.launcherglass.util.DesktopSizing
import com.cosmod.launcherglass.util.IconLogoOverrides
import com.cosmod.launcherglass.util.AutoIconStyle
import com.cosmod.launcherglass.util.CustomIconTone
import com.cosmod.launcherglass.util.GlassLogger
import com.cosmod.launcherglass.util.SuUtil
import com.cosmod.launcherglass.util.LsposedScopeStatus
import com.google.android.material.card.MaterialCardView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import com.google.android.material.R as M

class MainActivity : AppCompatActivity() {
    private var editedApp: Pair<String, String>? = null
    private val appIconList = AppIconListState()
    private val composeBackInput = DirectNavigationEventInput()
    // COUI search, popups and dialogs share Back with the activity's screen history.
    internal val composeBackOwner: NavigationEventDispatcherOwner = object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher(onBackCompletedFallback = {
            if (!(useCoui && rootTab() && kbeDashboard.onBack?.invoke()==true) && !goBack()) finish()
        }).apply { addInput(composeBackInput) }
    }
    private val communityIconPreset by lazy {
        resources.openRawResource(R.raw.community_icon_preset).bufferedReader().use {
            IconLogoOverrides.read(it.readLines())
        }
    }
    private lateinit var prefs: SharedPreferences
    private lateinit var root: LinearLayout
    private lateinit var page: FrameLayout
    private val executor = Executors.newSingleThreadExecutor()
    private val appearancePresets by lazy { AppearancePresets(java.io.File(filesDir,"appearance-presets")) }
    private var appearanceList:LinearLayout?=null
    private var savingAppearance=false
    private var pendingPresetExport:String?=null
    private val importSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) result.data?.data?.let(::importPreset)
    }
    private val exportSettings=registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id=pendingPresetExport
        pendingPresetExport=null
        if(uri!=null && id!=null)runPresetOperation {
            requireNotNull(contentResolver.openOutputStream(uri,"wt")).use {appearancePresets.export(id,it)}
            presetToast(R.string.ui_preset_exported)
        }
    }
    private data class Gate(val view: View, val allowed: () -> Boolean)
    private val gates = mutableListOf<Gate>()
    private val resets = mutableListOf<Pair<View, List<String>>>()
    private var currentScroll: androidx.core.widget.NestedScrollView? = null
    private var navigation=SettingsNavigation()
    private lateinit var screenHost:ModulePageHost
    private val sectionCards=mutableMapOf<SettingsScreen,View>()
    private val kbeDashboard=KbeDashboardState()
    private var dashboardShell:LinearLayout?=null
    private val dashboardRows=mutableMapOf<SettingsScreen,ComposeRect>()
    private var dashboardSource:ComposeRect?=null
    private val interfacePrefs by lazy { getSharedPreferences("kbe_ui", MODE_PRIVATE) }
    private var interfaceTheme=0
    internal val settingsPaletteChoice by lazy {
        SettingsPalette.fromKey(interfacePrefs.getString("color_scheme", null))
    }
    private var interfaceGlass by mutableStateOf(true)
    private var interfaceSnow by mutableStateOf(false)
    private var interfaceMelody by mutableStateOf(true)
    private val snowSurfaces=SnowSurfaces()
    private var snowfall:Snowfall?=null
    private var detailHeaderBottom=0
    private val bannerSound by lazy { BannerSound(this) }
    private var modulePageMotion:ModulePageMotion?=null
    private var tabMotion:ValueAnimator?=null
    private var queuedTab:SettingsScreen?=null
    private val rootTabs=listOf(SettingsScreen.HOME,SettingsScreen.MODULE,SettingsScreen.APP)
    private var settingsBody:LinearLayout?=null
    private var activeShell:View?=null
    private var visibleScreen=SettingsScreen.HOME
    private val scrollOffsets=mutableMapOf<SettingsScreen,Int>()
    private var bottomPill:CouiFloatingNavigationBar?=null
    private var moduleRestart:View?=null
    private var folderExpanded=true
    private var dockExpanded=false
    private val expandedSettingsSections=mutableSetOf<Int>()
    private var appearancePreview:ModuleAppearancePreview?=null
    private var previewWallpaper:android.graphics.Bitmap?=null
    private var previewWallpaperLoaded=false
    private var previewWallpaperLoading=false
    private var previewWallpaperRevision=0
    private var previewGlyphs: List<AppearanceIcons.Sample> = emptyList()
    private val visiblePreviews = mutableListOf<ModuleAppearancePreview>()
    private val appPreviewIcon by lazy { AppearanceIcons.app(this) }
    private var systemInsets = androidx.core.graphics.Insets.NONE
    private var activePopup: CouiGlassPopup? = null
    private val wallpaperReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { reloadPreviewWallpaper() }
    }
    private val wallpaperColorsListener = android.app.WallpaperManager.OnColorsChangedListener { _, which ->
        if (which and android.app.WallpaperManager.FLAG_SYSTEM != 0) reloadPreviewWallpaper()
    }
    private var statusText: TextView? = null
    private var statusDot: View? = null
    private var lsposedText:TextView?=null
    private var statusHint:TextView?=null
    private var fluxWarning:MaterialCardView?=null
    private var fluxPulse:ValueAnimator?=null
    private val fluxWarningRed = Color.rgb(204, 20, 35)
    private val systemColorObserver = object : android.database.ContentObserver(
        android.os.Handler(android.os.Looper.getMainLooper())
    ) {
        override fun onChange(selfChange: Boolean) {
            visiblePreviews.forEach { it.refresh() }
            bottomPill?.invalidateBackdrop()
            activePopup?.invalidateBackdrop()
        }
    }
    private val supportListener=SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        runOnUiThread {
            visiblePreviews.forEach { it.refresh() }
            bottomPill?.invalidateBackdrop()
            activePopup?.invalidateBackdrop()
        }
        if(key==SettingsProvider.KEY_MODULE_LOGGING)com.cosmod.launcherglass.util.GlassLogger.enabled=bool(SettingsProvider.KEY_MODULE_LOGGING)
        if(key==SettingsProvider.KEY_NATIVE_FLUX_SUPPORT)runOnUiThread {updateFluxWarning()}
    }
    private var scopeState:LsposedScopeStatus.State?=null
    private var moduleToggle:View?=null
    private var moduleBlink:ValueAnimator?=null
    private var moduleBlinkTarget:View?=null
    private var overviewResumed=false
    private var statusEpoch=0
    private var restartBusy = false
    private var updatingUi = false
    private val refreshers = mutableListOf<() -> Unit>()
    private enum class IconTab(val label: Int) {
        DESIGN(R.string.ui_icons_tab_design),
        BLUR(R.string.ui_icons_tab_blur),
        OTHER(R.string.ui_icons_tab_other)
    }
    private enum class FolderTab(val label: Int) {
        DESIGN(R.string.ui_icons_tab_design),
        BLUR(R.string.ui_icons_tab_blur)
    }
    private enum class WidgetTab(val label: Int) {
        GENERAL(R.string.ui_widget_tab_general),
        STYLE(R.string.ui_widget_tab_style),
        COLORS(R.string.ui_widget_tab_colors)
    }
    private var iconTab by mutableStateOf(IconTab.DESIGN)
    private var widgetTab by mutableStateOf(WidgetTab.GENERAL)
    private var folderTab by mutableStateOf(FolderTab.DESIGN)
    private var folderCustomTabs by mutableStateOf(false)
    private val toggleViews = mutableListOf<Pair<SquareAction,String>>()
    private val switches = mutableListOf<Pair<CompoundButton,String>>()
    private var useCoui = true
    private val cancelHolds = mutableListOf<() -> Unit>()
    private val primary get() = color(M.attr.colorPrimary)
    private val controlAccent get() = settingsPalette?.primary?.toArgb() ?: ContextCompat.getColor(this,R.color.ui_control_accent)
    private val onSurface get() = color(M.attr.colorOnSurface)
    private val secondaryText get() = color(M.attr.colorOnSurfaceVariant)
    private val derivedSettingsPalette by lazy {
        settingsColorScheme(this, resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES, settingsPaletteChoice)
    }
    internal val settingsPalette get() = if(useCoui)derivedSettingsPalette else null
    private fun color(attr: Int) = settingsViewColor(this, attr)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    // A scoped (folder/dock) key that was never saved inherits the current icon value.
    private fun bool(key:String):Boolean = ScopedSettingsKeys.scopeOf(key)?.let {scope ->
        prefs.getBoolean(key,SettingsDefaults.inheritedGlassBoolean(prefs,scope,requireNotNull(scope.base(key))))}
        ?: prefs.getBoolean(key,SettingsDefaults.boolean(key))
    private fun number(key:String):Int {
        val scope=ScopedSettingsKeys.scopeOf(key)
        val base=scope?.base(key)
        val value=if(scope!=null && base!=null)prefs.getInt(key,SettingsDefaults.inheritedGlassInteger(prefs,scope,base))
            else prefs.getInt(key,SettingsDefaults.integer(key))
        return if((base ?: key)==SettingsProvider.KEY_BLUR_STYLE)com.cosmod.launcherglass.util.MaterialMode.normalize(value)else value
    }
    private fun master() = bool(SettingsProvider.KEY_ENABLED)
    private fun colorOnly() = number(SettingsProvider.KEY_BLUR_STYLE)==SettingsProvider.BLUR_STYLE_COLOR
    private fun blur() = master() && bool(SettingsProvider.KEY_BLUR_ENABLED)
    private fun dockOwn()=master() && bool(SettingsProvider.KEY_DOCK_ENABLED) && bool(DockSettingsKeys.OWN) &&
        !bool(SettingsProvider.KEY_DOCK_AUTO_APPEARANCE)

    override fun attachBaseContext(newBase: Context) {
        com.cosmod.launcherglass.util.StartupTrace.mark(newBase, "MainActivity attaching")
        UiLanguage.migrateLegacyChoice(newBase)
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.cosmod.launcherglass.util.StartupTrace.mark(this, "MainActivity creating")
        prefs = getSharedPreferences(SettingsProvider.PREFS_NAME, MODE_PRIVATE)
        useCoui = !bool(SettingsProvider.KEY_LEGACY_INTERFACE)
        if(useCoui){
            interfaceTheme=interfacePrefs.getInt("theme",0).coerceIn(0,2)
            delegate.localNightMode=when(interfaceTheme) {
                1 -> AppCompatDelegate.MODE_NIGHT_NO
                2 -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            setTheme(R.style.Theme_LauncherGlass_Coui)
        }
        super.onCreate(savedInstanceState)
        com.cosmod.launcherglass.util.StartupTrace.mark(this, "Activity theme and superclass ready")
        interfaceGlass=interfacePrefs.getBoolean("glass",true)
        interfaceSnow=interfacePrefs.getBoolean("snow",false)
        interfaceMelody=interfacePrefs.getBoolean("melody",true)
        pendingPresetExport=savedInstanceState?.getString("pendingPresetExport")
        savedInstanceState?.getIntArray("expandedSettingsSections")?.let { expandedSettingsSections.addAll(it.toList()) }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (useCoui) {
            window.navigationBarColor = Color.TRANSPARENT
            window.isNavigationBarContrastEnforced = false
        }
        SettingsDefaults.initialize(this, prefs)
        com.cosmod.launcherglass.util.StartupTrace.mark(this, "Activity preferences ready")
        com.cosmod.launcherglass.util.GlassLogger.enabled=bool(SettingsProvider.KEY_MODULE_LOGGING)
        prefs.registerOnSharedPreferenceChangeListener(supportListener)
        registerReceiver(wallpaperReceiver, IntentFilter(Intent.ACTION_WALLPAPER_CHANGED), Context.RECEIVER_EXPORTED)
        android.app.WallpaperManager.getInstance(this).addOnColorsChangedListener(
            wallpaperColorsListener, android.os.Handler(android.os.Looper.getMainLooper()))
        com.cosmod.launcherglass.util.SystemIconColors.changedUris().forEach { uri ->
            runCatching { contentResolver.registerContentObserver(uri, false, systemColorObserver) }
        }
        navigation=SettingsNavigation(savedInstanceState?.getIntArray("navigation"))
        iconTab=IconTab.entries.getOrElse(savedInstanceState?.getInt("iconTab") ?: 0) { IconTab.DESIGN }
        savedInstanceState?.getString("editedAppPackage")?.let {
            editedApp=it to savedInstanceState.getString("editedAppLabel").orEmpty().ifBlank { it }
        }
        savedInstanceState?.let {
            appIconList.editing = it.getBoolean("editingAppIcons")
            appIconList.selected = it.getStringArrayList("logoSelection").orEmpty().toSet()
            appIconList.searching = it.getBoolean("appIconSearchOpen")
            appIconList.query = it.getString("appIconQuery").orEmpty()
            appIconList.scroll = androidx.compose.foundation.lazy.LazyListState(
                it.getInt("appIconFirstVisible"), it.getInt("appIconFirstVisibleOffset"))
        }
        savedInstanceState?.let { scrollOffsets[navigation.current] = it.getInt("scrollOffset") }
        root = column().apply { setBackgroundColor(color(M.attr.colorSurface)) }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            systemInsets = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            updateScreenInsets()
            insets
        }
        page = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        root.addView(page, LinearLayout.LayoutParams(-1, -1))
        screenHost=ModulePageHost(this)
        page.addView(screenHost,FrameLayout.LayoutParams(-1,-1))
        if(useCoui){
            snowfall=Snowfall(this,snowSurfaces).also {
                it.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                page.addView(it,FrameLayout.LayoutParams(-1,-1))
            }
        }
        com.cosmod.launcherglass.util.StartupTrace.mark(this, "Building initial page")
        showPage(false)
        com.cosmod.launcherglass.util.StartupTrace.mark(this, "Initial page ready")
        if(savedInstanceState==null && (intent?.action==Intent.ACTION_SEND || intent?.action==Intent.ACTION_VIEW)){
            @Suppress("DEPRECATION")
            val incoming=if(intent.action==Intent.ACTION_SEND)intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)else intent.data
            if(incoming?.scheme=="content")importPreset(incoming)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (useCoui || navigation.current == SettingsScreen.APP_ICONS) {
                    composeBackInput.backCompleted()
                    return
                }
                if (goBack()) return
                isEnabled = false; onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        com.cosmod.launcherglass.util.StartupTrace.mark(this, "MainActivity resumed")
        overviewResumed=true
        kbeDashboard.resumed=true
        updateInterfaceSnow()
        if(::prefs.isInitialized) {
            reloadPreviewWallpaper()
            refreshControls()
            updateStatus()
            val epoch=++statusEpoch
            executor.execute {
                val state=LsposedScopeStatus.read(this)
                runOnUiThread { if(epoch==statusEpoch && !isDestroyed) { scopeState=state;updateStatus() } }
            }
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pendingPresetExport",pendingPresetExport)
        outState.putIntArray("expandedSettingsSections",expandedSettingsSections.toIntArray())
        outState.putIntArray("navigation",navigation.save())
        outState.putInt("scrollOffset", if(navigation.previewing)scrollOffsets[navigation.committed] ?: 0 else currentScroll?.scrollY ?: 0)
        outState.putInt("iconTab",iconTab.ordinal)
        editedApp?.let { (name,label) ->
            outState.putString("editedAppPackage",name)
            outState.putString("editedAppLabel",label)
        }
        outState.putStringArrayList("logoSelection", ArrayList(appIconList.selected))
        outState.putBoolean("editingAppIcons", appIconList.editing)
        outState.putBoolean("appIconSearchOpen", appIconList.searching)
        outState.putString("appIconQuery", appIconList.query)
        outState.putInt("appIconFirstVisible", appIconList.scroll.firstVisibleItemIndex)
        outState.putInt("appIconFirstVisibleOffset", appIconList.scroll.firstVisibleItemScrollOffset)
        super.onSaveInstanceState(outState)
    }
    override fun onPause() {
        activePopup?.dismissImmediately();activePopup=null
        overviewResumed=false;stopModuleBlink();stopFluxPulse()
        kbeDashboard.resumed=false
        updateInterfaceSnow()
        if(useCoui)bannerSound.stop()
        cancelHolds.toList().forEach { it() };super.onPause()
    }
    override fun onDestroy() {
        queuedTab=null
        tabMotion?.end()
        modulePageMotion?.finish()
        composeBackOwner.navigationEventDispatcher.dispose()
        if (::prefs.isInitialized) prefs.unregisterOnSharedPreferenceChangeListener(supportListener)
        contentResolver.unregisterContentObserver(systemColorObserver)
        unregisterReceiver(wallpaperReceiver)
        android.app.WallpaperManager.getInstance(this).removeOnColorsChangedListener(wallpaperColorsListener)
        executor.shutdown()
        super.onDestroy()
    }
    private fun refreshControls() {
        updatingUi = true
        try {
            toggleViews.forEach { (button,key) ->
                button.isChecked=bool(key)
                button.glyph.imageTintList=ColorStateList.valueOf(if(bool(key))Color.WHITE else secondaryText)
                button.backgroundTintList=ColorStateList.valueOf(if(bool(key))controlAccent else color(M.attr.colorSurfaceContainerHigh))
            }
            switches.forEach { (view,key) -> if(view.isChecked!=bool(key))view.isChecked=bool(key) }
            refreshers.forEach { it() }
        } finally { updatingUi=false }
        updateGates()
    }
    private val reveals=java.util.WeakHashMap<View,ValueAnimator>()
    private val disclosureTiming=android.view.animation.PathInterpolator(.38f,0f,.24f,1f)
    private fun reveal(view:View,open:Boolean) {
        val previous=reveals.remove(view)
        val from=(previous?.animatedValue as? Int) ?: if(view.visibility==View.GONE)0 else view.height
        previous?.cancel()
        val parent=view.parent as View
        val width=(parent.width-parent.paddingLeft-parent.paddingRight).coerceAtLeast(1)
        val to=if(open){
            view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
            view.measuredHeight
        }else 0
        if(!ValueAnimator.areAnimatorsEnabled() || from==to){
            view.visibility=if(open)View.VISIBLE else View.GONE
            view.layoutParams=view.layoutParams.apply {height=ViewGroup.LayoutParams.WRAP_CONTENT}
            return
        }
        view.visibility=View.VISIBLE
        view.layoutParams=view.layoutParams.apply { height=from }
        val animator=ValueAnimator.ofInt(from,to).apply {
            duration=340;interpolator=disclosureTiming
            addUpdateListener { view.layoutParams=view.layoutParams.apply { height=(it.animatedValue as Int).coerceAtLeast(0) } }
            addListener(object:android.animation.AnimatorListenerAdapter(){
                private var canceled=false
                override fun onAnimationCancel(a:android.animation.Animator){canceled=true}
                override fun onAnimationEnd(a:android.animation.Animator){if(!canceled){view.visibility=if(open)View.VISIBLE else View.GONE;view.layoutParams=view.layoutParams.apply {height=ViewGroup.LayoutParams.WRAP_CONTENT};reveals.remove(view)}}
            })
        }
        reveals[view]=animator;animator.start()
    }
    private fun layoutTransition(parent: ViewGroup, durationMs:Long=264) {
        if(!parent.isLaidOut || !ValueAnimator.areAnimatorsEnabled())return
        val change=androidx.transition.TransitionSet().apply {
            addTransition(androidx.transition.ChangeBounds())
            addTransition(androidx.transition.Fade())
            duration=durationMs;interpolator=disclosureTiming
            // The action strip owns its widths and glyphs. ChangeBounds must
            // never capture and animate the same cells a second time.
            excludeTarget(ConnectedActions::class.java,true)
            excludeChildren(ConnectedActions::class.java,true)
        }
        TransitionManager.beginDelayedTransition(parent,change)
    }
    private fun pulse(view:View,time:Long=1000) { (view.parent as? ConnectedActions)?.pulse(view,time) }


    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = (if (useCoui) CouiPressRow(this) else LinearLayout(this)).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun text(value: CharSequence, size: Float = 16f, muted: Boolean = false, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size
        setTextColor(if (muted) secondaryText else onSurface)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
    }
    private fun add(parent: LinearLayout, child: View, top: Int = 0, bottom: Int = 0) {
        parent.addView(child, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top); bottomMargin = dp(bottom) })
    }
    private fun space(parent: LinearLayout, height: Int) { parent.addView(Space(this), LinearLayout.LayoutParams(1, dp(height))) }
    private fun groupHeading(parent: LinearLayout, label: Int, top: Int = 0) {
        add(parent, text(getString(label), 13f, muted = true).apply {
            isAccessibilityHeading = true
            setPaddingRelative(dp(CouiGeometry.PAGE_INSET_DP), 0, dp(CouiGeometry.PAGE_INSET_DP), 0)
        }, top = top, bottom = 8)
    }
    private fun haptic(view: View, tick: Boolean = false) {
        view.performHapticFeedback(if (tick) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.CONFIRM)
    }
    private fun card(content: View, inner: Boolean = false, contentInset: Int = 0): MaterialCardView =
        if (useCoui) CouiCardView.group(this, content, inner, contentInset).also { card ->
            val route=navigation.current
            snowSurfaces.trackCard(card) {
                if(navigation.current==route)detailHeaderBottom else Int.MAX_VALUE
            }
        } else MaterialCardView(this).apply {
            cardElevation = 0f
            radius = dp(if (inner) 20 else 28).toFloat()
            strokeWidth = 0
            setCardBackgroundColor(color(if (inner) M.attr.colorSurfaceContainerHigh else M.attr.colorSurfaceContainerLow))
            addView(content)
        }

    private fun actionButton(primary: Boolean = false): MaterialButton = when {
        useCoui -> CouiActionButton(this,
            if (primary) CouiActionButton.Emphasis.PRIMARY else CouiActionButton.Emphasis.SECONDARY)
        primary -> MaterialButton(this)
        else -> MaterialButton(this, null, M.attr.materialButtonOutlinedStyle)
    }
    private fun divider(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(color(M.attr.colorOutlineVariant)) },
            LinearLayout.LayoutParams(-1, if (useCoui) 1 else dp(1)).apply {
                val inset = dp(if (useCoui) 16 else 20)
                marginStart = inset
                marginEnd = inset
            })
    }
    private fun gate(view: View, allowed: () -> Boolean) { gates.add(Gate(view, allowed)) }
    private fun enableTree(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) for (i in 0 until view.childCount) enableTree(view.getChildAt(i), enabled)
    }
    private fun updateGates() {
        val ordered = gates.sortedBy { gate ->
            generateSequence(gate.view.parent as? View) { it.parent as? View }.count()
        }
        ordered.forEach {
            var ancestor = it.view.parent as? View
            var dimmedParent = false
            while (ancestor != null && ancestor !== page) {
                if (!ancestor.isEnabled) { dimmedParent = true; break }
                ancestor = ancestor.parent as? View
            }
            val allowed = it.allowed()
            enableTree(it.view, allowed && !dimmedParent)
            it.view.alpha = if (!allowed && !dimmedParent) .38f else 1f
        }
        resets.forEach { (view, keys) ->
            var ancestor = view.parent as? View
            var allowed = true
            while (ancestor != null && ancestor !== page) {
                val node = ancestor ?: break
                if (!node.isEnabled) { allowed = false; break }
                ancestor = node.parent as? View
            }
            val changed = keys.any { key ->
                val default = SettingsDefaults.value(key)
                if (default is Boolean) bool(key) != default else number(key) != default
            }
            view.isEnabled = allowed && changed
            view.alpha = if (allowed && !changed) .65f else 1f
        }
    }
    private fun save(key: String, value: Any, related: SharedPreferences.Editor.() -> Unit = {}) {
        if(updatingUi)return
        if (key == SettingsProvider.KEY_LEGACY_INTERFACE) {
            prefs.edit().putBoolean(key, value as Boolean).apply()
            recreate()
            return
        }
        val changesLayout=ScopedSettingsKeys.isOwnKey(key) ||
            key==SettingsProvider.KEY_DOCK_AUTO_APPEARANCE || key==SettingsProvider.KEY_CUSTOM_FOLDER_TRANSPARENT ||
            key==SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL || key==SettingsProvider.KEY_PHOTO_WIDGET_STYLE ||
            key==WidgetSettings.ELEMENTS_FOLLOW_BG ||
            key==CustomIconTone.ENABLED || key==AutoIconStyle.LOGO_COLOR
        if(navigation.current.tab==1 && changesLayout){
            settingsBody?.let {layoutTransition(it)}
        }
        if(changesLayout || key==AutoIconStyle.THEME || key==AutoIconStyle.DEFAULT_THEME ||
            key==SettingsProvider.KEY_AUTO_FOLDER_TINT || key==SettingsProvider.KEY_DOCK_ENABLED ||
            key==SettingsProvider.KEY_PHOTO_WIDGET_BLUR || key==WidgetSettings.SCOPE ||
            ScopedSettingsKeys.baseOf(key)==SettingsProvider.KEY_BLUR_STYLE){
            visiblePreviews.forEach(ModuleAppearancePreview::animateMaterialChange)
        }
        prefs.edit().apply {
            // Own settings start as a copy of the icon values instead of jumping to defaults.
            ScopedSettingsKeys.all.firstOrNull {it.own==key}?.takeIf {value==true}?.let {scope ->
                scope.integers.forEach {base ->
                    val own=scope.key(base)
                    if(!prefs.contains(own))putInt(own,when {
                        scope!==FolderSettingsKeys && base==SettingsProvider.KEY_BLUR_STYLE && colorOnly() -> SettingsProvider.BLUR_STYLE_FROSTED
                        else -> SettingsDefaults.inheritedGlassInteger(prefs,scope,base)
                    })
                }
                scope.booleans.forEach {base ->
                    val own=scope.key(base)
                    if(!prefs.contains(own))putBoolean(own,SettingsDefaults.inheritedGlassBoolean(prefs,scope,base))
                }
            }
            related()
            when(value) { is Boolean -> putBoolean(key, value); is Int -> putInt(key, value) } }.apply()
        contentResolver.notifyChange(SettingsProvider.CONTENT_URI, null)
        if(prefs.getBoolean(WallpaperProfiles.ENABLED,true))WallpaperProfiles.saveCurrent(this,prefs)
        appearancePreview?.refresh()
        if(key==AutoIconStyle.DETAILS){showPage(modeChange=true);return}
        if (key == SettingsProvider.KEY_LEGACY_GLASS_EDGE || key in EdgeSettings.allKeys ||
            (navigation.current == SettingsScreen.WIDGETS && key in WidgetSettings.allKeys)) {
            visiblePreviews.forEach { it.refresh() }
        }
        updateGates();updateStatus()
        if(key in ModuleFeatures.keys || ScopedSettingsKeys.isOwnKey(key) || key==SettingsProvider.KEY_DEVELOPER_MODE ||
            key==SettingsProvider.KEY_LEGACY_GLASS_EDGE || key in EdgeSettings.allKeys ||
            key==SettingsProvider.KEY_FOLDER_BLUR_ENABLED ||
            key==WallpaperProfiles.ENABLED || key==SettingsProvider.KEY_BLUR_STYLE ||
            key==AutoIconStyle.MATERIAL || key==com.cosmod.launcherglass.util.LogoColor.ENABLED ||
            key in listOf(SettingsProvider.KEY_PHOTO_WIDGET_BLUR, SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL,
                SettingsProvider.KEY_PHOTO_WIDGET_STYLE, SettingsProvider.KEY_PHOTO_WIDGET_TINT,
                SettingsProvider.KEY_PHOTO_WIDGET_GLOW, WidgetSettings.WALLPAPER_TINT,
                WidgetSettings.BG_TINT_ENABLED, WidgetSettings.BG_TINT_WALLPAPER,
                WidgetSettings.ELEMENTS_FOLLOW_BG, WidgetSettings.LOGO_TINT) ||
            key==CustomIconTone.ENABLED || key==AutoIconStyle.LOGO_COLOR)refreshControls()
    }
    private fun resetToDefaults(keys: List<String>) {
        val editor=prefs.edit()
        keys.forEach { item -> when(val value=SettingsDefaults.value(item)) {
            is Boolean -> editor.putBoolean(item,value)
            is Int -> editor.putInt(item,value)
        } }
        editor.apply()
        contentResolver.notifyChange(SettingsProvider.CONTENT_URI,null)
        refreshControls()
    }
    private fun toggle(label: String, key: String): View =
        if (useCoui) sectionSwitch(label, key) else makeSwitch(label, key)

    private fun sectionSwitch(label: String, key: String): CompoundButton =
        (if (useCoui) CouiSwitch(this, controlAccent) else MaterialSwitch(this).apply {
            trackTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),
                intArrayOf(controlAccent,color(M.attr.colorSurfaceContainerHigh)))
            thumbTintList=ColorStateList.valueOf(Color.WHITE)
        }).apply {
            isChecked = bool(key)
            contentDescription = label
            setOnCheckedChangeListener { view, checked ->
                if (!updatingUi) { haptic(view); save(key, checked) }
            }
            switches.add(this to key)
        }

    private fun reset(key: String): View = if (useCoui) {
        iconButton(R.drawable.ic_restart, getString(R.string.ui_reset_defaults)) { confirmReset(key) }
            .also { resets.add(it to resetKeys(key)) }
    } else resetButton(key)

    private fun actions(views: List<View>): View = if (useCoui) row().apply {
        views.forEach { addView(it) }
    } else ConnectedActions(this, views)

    private fun rowRipple(view: View, foreground: Boolean = false) {
        if (useCoui) {
            val highlight = android.graphics.drawable.StateListDrawable().apply {
                val fill = (onSurface and 0xffffff) or 0x16000000
                addState(intArrayOf(android.R.attr.state_pressed), android.graphics.drawable.ColorDrawable(fill))
                addState(intArrayOf(android.R.attr.state_focused), android.graphics.drawable.ColorDrawable(fill))
                addState(intArrayOf(), android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setEnterFadeDuration(50); setExitFadeDuration(160)
            }
            if (foreground) view.foreground = highlight else view.background = highlight
            return
        }
        val value = android.util.TypedValue()
        if (theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)) view.setBackgroundResource(value.resourceId)
    }
    private fun screenTitle(screen:SettingsScreen=navigation.current)=when(screen) {
        SettingsScreen.HOME -> getString(R.string.ui_nav_home)
        SettingsScreen.MODULE -> getString(R.string.ui_nav_module)
        SettingsScreen.APP -> getString(R.string.ui_about)
        SettingsScreen.APP_SETTINGS -> getString(R.string.ui_settings)
        SettingsScreen.CONTRIBUTORS -> getString(R.string.ui_credits_title)
        SettingsScreen.COLORS -> getString(R.string.ui_nav_colors)
        SettingsScreen.BLUR -> getString(R.string.ui_background_blur)
        SettingsScreen.ICONS -> getString(R.string.ui_icon_design)
        SettingsScreen.FOLDERS -> getString(R.string.ui_nav_folders)
        SettingsScreen.DOCK -> getString(R.string.ui_nav_dock)
        SettingsScreen.WIDGETS -> getString(R.string.ui_widgets)
        SettingsScreen.DESKTOP -> getString(R.string.ui_desktop_title)
        SettingsScreen.APP_ICONS -> getString(R.string.ui_desktop_app_icons)
        SettingsScreen.APP_ICON_EDITOR -> editedApp?.second ?: getString(R.string.ui_desktop_app_icons)
        SettingsScreen.POSITIONS -> getString(R.string.ui_desktop_title)
        SettingsScreen.WALLPAPERS -> getString(R.string.ui_group_personalization)
        SettingsScreen.BEHAVIOR -> getString(R.string.ui_nav_behavior)
        SettingsScreen.DEVELOPER -> getString(R.string.ui_developer_mode)
        SettingsScreen.ANIMATIONS -> getString(R.string.ui_app_animation_title)
        SettingsScreen.ICON_STUDIO -> getString(R.string.ui_group_icons)
        SettingsScreen.WORKSPACE -> getString(R.string.ui_group_workspace)
        SettingsScreen.PERSONALIZATION -> getString(R.string.ui_group_personalization)
    }
    private fun navigate(screen:SettingsScreen){
        if(useCoui && rootTab() && rootTab(screen)){
            changeDashboardTab(screen.tab)
            return
        }
        if(tabMotion!=null && rootTab(screen)){
            queuedTab=screen.takeIf {it!=navigation.current}
            return
        }
        if(!navigation.open(screen))return
        if(screen==SettingsScreen.ICON_STUDIO)iconTab=IconTab.DESIGN
        if(screen==SettingsScreen.WIDGETS)widgetTab=WidgetTab.GENERAL
        if (screen == SettingsScreen.APP_ICONS) {
            appIconList.setEdit(false)
            appIconList.setSearch(false)
            appIconList.scroll = androidx.compose.foundation.lazy.LazyListState()
            appIconList.editorSource=null
        }
        when(screen){
            SettingsScreen.FOLDERS -> {
                folderExpanded=true
                folderTab=FolderTab.DESIGN
                folderCustomTabs=bool(FolderSettingsKeys.OWN)
            }
            SettingsScreen.DOCK -> dockExpanded=true
            else -> Unit
        }
        showPage()
    }
    private fun goBack(): Boolean {
        if (navigation.current == SettingsScreen.APP_ICONS) {
            when {
                appIconList.dialog != null -> { appIconList.dialog = null; return true }
                appIconList.searching -> {
                    WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.ime())
                    appIconList.setSearch(false)
                    return true
                }
                appIconList.editing -> { appIconList.setEdit(false); return true }
            }
        }
        if(useCoui && rootTab()){
            if(navigation.current==SettingsScreen.HOME)return false
            navigate(SettingsScreen.HOME)
            return true
        }
        if (!navigation.back()) return false
        showPage(backwards = true)
        return true
    }

    private fun pageHeader(): View {
        return MaterialToolbar(this).apply {
            title = screenTitle()
            minimumHeight = dp(64)
            setTitleTextAppearance(context, M.style.TextAppearance_Material3_TitleLarge)
            setTitleTextColor(onSurface)
            if (!rootTab() && navigation.canGoBack) {
                setNavigationIcon(R.drawable.ic_arrow_back)
                navigationIcon?.mutate()?.setTint(onSurface)
                navigationContentDescription = getString(R.string.ui_back)
                setNavigationOnClickListener { haptic(it); goBack() }
            }
        }
    }

    private fun rootTab(screen:SettingsScreen=navigation.current) = screen in rootTabs
    private fun couiIconStudio() = useCoui && navigation.current == SettingsScreen.ICON_STUDIO

    private fun updateScreenInsets() {
        val bars = systemInsets
        root.setPadding(bars.left, if (useCoui) 0 else bars.top, bars.right, if (useCoui) 0 else bars.bottom)
        bottomPill?.let { it.layoutParams = (it.layoutParams as FrameLayout.LayoutParams).apply {
            bottomMargin = navigationPillBottomMargin()
        } }
        moduleRestart?.let { it.layoutParams = (it.layoutParams as FrameLayout.LayoutParams).apply {
            bottomMargin = dp(92) + bottomInset()
        } }
    }

    private fun bottomInset() = if (useCoui) systemInsets.bottom else 0
    private fun navigationPillBottomMargin() = bottomInset() +
        dp(12 - if (useCoui) CouiFloatingNavigationBar.DRAG_BOTTOM_DP else 0)

    private fun couiSwitchRow(label: String, key: String, subtitle: CharSequence?, expanded: Boolean,
        onExpand: ((Boolean) -> Unit)?): LinearLayout {
        var checked by mutableStateOf(bool(key))
        var isExpanded by mutableStateOf(expanded)
        refreshers.add { checked=bool(key) }
        fun toggle(next:Boolean) {
            checked=next
            save(key,next)
        }
        fun expand(){
            isExpanded=!isExpanded
            onExpand?.invoke(isExpanded)
        }
        return kbePreference(this) { enabled ->
            val reset=if(enabled && key!=SettingsProvider.KEY_LEGACY_INTERFACE)
                Modifier.pointerInput(key) {
                    // Observe the press without replacing COUI's switch gesture and feedback.
                    awaitEachGesture {
                        val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                        val released=withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            do {
                                val event=awaitPointerEvent(PointerEventPass.Initial)
                                val pointer=event.changes.firstOrNull {it.id==down.id}
                                if(pointer==null || !pointer.pressed ||
                                    (pointer.position-down.position).getDistance()>viewConfiguration.touchSlop) break
                            }while(true)
                            true
                        }
                        if(released==null){
                            confirmReset(key)
                            do {
                                val event=awaitPointerEvent(PointerEventPass.Initial)
                                event.changes.forEach { it.consume() }
                            }while(event.changes.any { it.pressed })
                        }
                    }
                } else Modifier
            KbeTheme(interfaceGlass) {
                if(onExpand==null)SwitchPreference(title=label,summary=subtitle?.toString(),
                    checked=checked,enabled=enabled,modifier=reset,onCheckedChange=::toggle)
                else BasicComponent(title=label,summary=subtitle?.toString(),enabled=enabled,modifier=reset,
                    onClick=::expand,endActions={
                        io.github.suqi8.coui.kmp.basic.Switch(checked=checked,onCheckedChange=::toggle,enabled=enabled)
                        IconButton(onClick=::expand,enabled=enabled) {
                            Icon(ImageVector.vectorResource(R.drawable.ic_expand_more),
                                getString(if(isExpanded)R.string.ui_collapse else R.string.ui_expand),
                                modifier=Modifier.graphicsLayer {rotationZ=if(isExpanded)180f else 0f},tint=COUITheme.colorScheme.labelSecondary)
                        }
                    })
            }
        }
    }

    private fun iconButton(icon: Int, label: String, action: (View) -> Unit): View =
        CouiIconButton(this, secondaryText, color(M.attr.colorSurfaceContainerHigh)).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setImageResource(icon); contentDescription = label
            setOnClickListener { haptic(it); action(it) }
        }

    private fun showPage(animate:Boolean=true,backwards:Boolean=false,modeChange:Boolean=false) {
        queuedTab=null
        tabMotion?.end()
        modulePageMotion?.finish()
        screenHost.sliding=false
        val screen=navigation.current
        val previousScreen=visibleScreen
        val tile=if(!backwards && previousScreen!=screen)sectionCards[screen]else null
        val editorNavigation=if(backwards)screen==SettingsScreen.APP_ICONS && previousScreen==SettingsScreen.APP_ICON_EDITOR
            else screen==SettingsScreen.APP_ICON_EDITOR && previousScreen==SettingsScreen.APP_ICONS
        val editorBounds=if(editorNavigation)appIconEditorBounds()else null
        val source=dashboardSource
        dashboardSource=null
        val cardBounds=if(backwards)null else tile?.let {ModulePageMotion.cardBounds(screenHost,it)}
            ?: editorBounds ?: dashboardBounds(source)
        val cardRadius=(tile as? MaterialCardView)?.radius ?: dp(22).toFloat()
        currentScroll?.let {scrollOffsets[previousScreen]=it.scrollY}
        val old=activeShell
        old?.animate()?.cancel()
        old?.alpha=1f
        old?.translationX=0f
        for(i in screenHost.childCount-1 downTo 0){val child=screenHost.getChildAt(i);if(child!==old)screenHost.removeView(child)}
        val animated=animate && old!=null && ValueAnimator.areAnimatorsEnabled()
        val slideBetweenTabs=animated && !useCoui && !modeChange && screenHost.width>0 && previousScreen!=screen && rootTab(previousScreen) && rootTab(screen)
        // Home and Settings sit two pages apart. Include the real Module page between them.
        val middle=if(slideBetweenTabs && kotlin.math.abs(screen.tab-previousScreen.tab)==2)buildPage(SettingsScreen.MODULE)else null
        val shell=buildPage(screen)
        activeShell=shell
        shell.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        visibleScreen=screen
        kbeDashboard.shown=rootTab(screen)
        val scroll=currentScroll
        val y=scrollOffsets[screen] ?: 0
        updateGates();updateStatus();updateNavigationPill()
        if(slideBetweenTabs){
            slideTabs(previousScreen,screen,old,middle,shell)
            return
        }
        if(animated && shell!==old){
            val closingTile=if(backwards)sectionCards[previousScreen]else null
            val closingBounds=if(backwards)editorBounds
                ?: dashboardBounds(dashboardRows[previousScreen].takeIf {rootTab(screen)}) else null
            if(cardBounds!=null || closingTile!=null || closingBounds!=null){
                val navigationBar=bottomPill?.takeIf {useCoui && (rootTab(previousScreen) || rootTab(screen))}
                navigationBar?.visibility=View.VISIBLE
                navigationBar?.isEnabled=false
                navigationBar?.alpha=if(cardBounds!=null)1f else 0f
                old.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                if(cardBounds!=null)shell.alpha=0f
                else old.bringToFront()
                shell.doOnPreDraw {
                    if(activeShell!==shell)return@doOnPreDraw
                    if(closingTile!=null)scroll?.scrollTo(0,y)
                    val bounds=cardBounds ?: closingBounds ?: closingTile?.let {ModulePageMotion.cardBounds(screenHost,it)}
                    if(bounds==null){
                        shell.alpha=1f
                        screenHost.removeView(old)
                        resetModuleNavigation()
                    }else {
                        val opening=cardBounds!=null
                        val radius=(closingTile as? MaterialCardView)?.radius ?: cardRadius
                        modulePageMotion=ModulePageMotion(screenHost,
                            if(opening)shell else old,bounds,radius,
                            opening,color(M.attr.colorSurface),color(M.attr.colorSurfaceContainerLow),
                            updateNavigation={progress -> navigationBar?.alpha=progress}) {
                            modulePageMotion=null
                            screenHost.removeView(old)
                            resetModuleNavigation()
                        }.also {it.start()}
                    }
                }
                return
            }
            if(modeChange){
                shell.setBackgroundColor(color(M.attr.colorSurface))
                shell.alpha=0f
                old.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                shell.doOnPreDraw {
                    if(activeShell!==shell)return@doOnPreDraw
                    scroll?.scrollTo(0,y)
                    shell.animate().alpha(1f).setDuration(240).setInterpolator(CherryEffects)
                        .withEndAction {screenHost.removeView(old)}.start()
                }
                return
            }
            val distance=dp(24).toFloat()*if(backwards)-1 else 1
            shell.alpha=0f;shell.translationX=distance
            old.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            old.animate().alpha(0f).translationX(-distance*.5f).setDuration(180).withEndAction {screenHost.removeView(old)}.start()
            shell.animate().alpha(1f).translationX(0f).setDuration(280).setInterpolator(CherryMotion).start()
        }else if(old!=null && shell!==old)screenHost.removeView(old)
    }

    private fun appIconEditorBounds():android.graphics.Rect? {
        val source=appIconList.editorSource ?: return null
        val origin=IntArray(2)
        screenHost.getLocationInWindow(origin)
        val bounds=android.graphics.Rect(source.left.roundToInt()-origin[0],source.top.roundToInt()-origin[1],
            source.right.roundToInt()-origin[0],source.bottom.roundToInt()-origin[1])
        return bounds.takeIf {it.intersect(0,0,screenHost.width,screenHost.height)}
    }

    private fun changeDashboardTab(index:Int){
        if(!rootTab())return
        val tab=rootTabs[index]
        navigation.open(tab)
        visibleScreen=tab
        kbeDashboard.page=index
        updateStatus()
    }

    private fun dashboardBounds(rect:ComposeRect?):android.graphics.Rect?{
        if(rect==null || rect.width<1f || rect.height<1f)return null
        val origin=IntArray(2)
        screenHost.getLocationInWindow(origin)
        return android.graphics.Rect(
            rect.left.roundToInt()-origin[0],rect.top.roundToInt()-origin[1],
            rect.right.roundToInt()-origin[0],rect.bottom.roundToInt()-origin[1],
        ).apply {
            if(!intersect(0,0,screenHost.width,screenHost.height))setEmpty()
        }.takeUnless {it.isEmpty}
    }

    private fun updateInterfaceSnow(){
        val dark=resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        snowfall?.update(overviewResumed && interfaceSnow,dark)
    }

    private fun kbeDashboardShell(screen:SettingsScreen):LinearLayout{
        kbeDashboard.page=screen.tab
        val shell=dashboardShell ?: column().also { host ->
            dashboardShell=host
            host.addView(ComposeView(this).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides composeBackOwner) {
                        KbeTheme(interfaceGlass,snowSurfaces,kbeDashboard.shown) {
                            KbeDashboard(kbeDashboard,::changeDashboardTab,
                                open={ route,bounds -> dashboardSource=bounds;navigate(route) },
                                toggleModule={ save(SettingsProvider.KEY_ENABLED,it) },
                                onReport={ shareReport { kbeDashboard.reportBusy=it } },
                                onRestart={ restart() },onTelegram=::openTelegram,onSupport=::openSupport,
                                onSource={ openCredit("https://github.com/immorgue/CherryPick-Icons") },
                                onMelody={ if(interfaceMelody)bannerSound.play() },
                                captureRow={ route,bounds -> dashboardRows[route]=bounds })
                        }
                    }
                }
            },LinearLayout.LayoutParams(-1,-1))
        }
        if(shell.parent==null)screenHost.addView(shell,FrameLayout.LayoutParams(-1,-1))
        return shell
    }

    private fun buildPage(screen:SettingsScreen):LinearLayout {
        sectionCards.clear()
        appearanceList=null
        clearPageControls()
        stopModuleBlink();moduleToggle=null
        stopFluxPulse()
        statusText=null;statusDot=null;lsposedText=null;statusHint=null;fluxWarning=null
        val appIconList=screen==SettingsScreen.APP_ICONS
        val appEditor=screen==SettingsScreen.APP_ICON_EDITOR
        val iconStudio=screen==SettingsScreen.ICON_STUDIO
        appearancePreview=null
        visiblePreviews.clear()
        if(useCoui && rootTab(screen)){
            currentScroll=null
            settingsBody=null
            return kbeDashboardShell(screen)
        }
        val shell=column()
        if(!useCoui && !appIconList)add(shell,pageHeader())
        val previewScope=when(screen){
            SettingsScreen.ICON_STUDIO -> "icons"
            SettingsScreen.COLORS,SettingsScreen.BLUR,SettingsScreen.ICONS -> "icons".takeIf {useCoui}
            SettingsScreen.FOLDERS -> "folders"
            SettingsScreen.DOCK -> "dock"
            SettingsScreen.WIDGETS -> "widgets".takeIf {useCoui}
            SettingsScreen.APP_ICON_EDITOR -> "app_icon"
            else -> null
        }
        if(previewScope!=null && !useCoui && !appEditor)addAppearancePreview(shell,previewScope)
        val scroll=androidx.core.widget.NestedScrollView(this).apply {
            isFillViewport=true
            clipToPadding=false
        }
        currentScroll=scroll
        val inset=dp(if(useCoui)16 else 20)
        val bottom=if(useCoui)24 else if(screen.tab==1)184 else 112
        val body=column().apply {setPadding(inset,dp(8),inset,dp(bottom))}
        settingsBody=body
        scroll.addView(body,ViewGroup.LayoutParams(-1,-2))
        if(appIconList){
            currentScroll=null
            addAppIconList(shell)
        }else if(useCoui){
            val previewGrid=previewScope=="icons"
            val maxHeight=minOf(if(appEditor)176 else if(previewGrid)216 else 152,
                maxOf(104,resources.configuration.screenHeightDp/4))
            val pinned=previewScope?.let { scope ->
                val preview=appearanceSample(scope,grid=previewGrid)
                appearancePreview=preview
                PinnedAppearancePreview(this,preview,dp(maxHeight),
                    dp(if(appEditor)64 else if(previewGrid)minOf(104,maxHeight-24).coerceAtLeast(64) else maxHeight),
                    previewGrid,scroll,compactRight=appEditor)
            }
            val actions=buildList {
                if(screen.tab==1)add(DetailAction(R.drawable.ic_restart,getString(R.string.ui_restart_launcher)) {restart()})
                if(iconStudio)add(DetailAction(R.drawable.ic_check,getString(R.string.ui_coui_done)) {goBack()})
            }
            shell.addView(ComposeView(this).apply {
                setContent {
                    KbeTheme(interfaceGlass,snowSurfaces) {
                        KbeDetail(screenTitle(screen),scroll,body,inset,pinned,{goBack()},actions,
                            onHeaderBottom={ bottom -> if(visibleScreen==screen)detailHeaderBottom=bottom },
                            belowPreview={
                                when(screen){
                                    SettingsScreen.ICON_STUDIO -> IconTabs { selectIconTab(it,body,scroll) }
                                    SettingsScreen.WIDGETS -> WidgetTabs { selectWidgetTab(it,body,scroll) }
                                    SettingsScreen.FOLDERS -> androidx.compose.animation.AnimatedVisibility(visible=folderCustomTabs) {
                                        FolderTabs { selectFolderTab(it,body,scroll) }
                                    }
                                    else -> Unit
                                }
                            }) {
                            activePopup?.invalidateBackdrop()
                        }
                    }
                }
            },LinearLayout.LayoutParams(-1,0,1f))
        }else if(appEditor){
            val viewport=FrameLayout(this)
            viewport.addView(scroll,FrameLayout.LayoutParams(-1,-1))
            val preview=appearanceSample("app_icon")
            appearancePreview=preview
            val expanded=dp(minOf(176,maxOf(104,resources.configuration.screenHeightDp/4)))
            val pinned=PinnedAppearancePreview(this,preview,expanded,dp(64),false,scroll,compactRight=true)
            viewport.addView(pinned,FrameLayout.LayoutParams(-1,expanded).apply {
                marginStart=inset;marginEnd=inset;topMargin=dp(8)
            })
            body.setPadding(inset,expanded+dp(24),inset,dp(bottom))
            scroll.doOnLayout {body.minimumHeight=scroll.height+pinned.collapseRange}
            scroll.setOnScrollChangeListener(androidx.core.widget.NestedScrollView.OnScrollChangeListener { _,_,y,_,_ ->
                val height=pinned.collapse(y)
                if(pinned.layoutParams.height!=height)pinned.layoutParams=pinned.layoutParams.apply {this.height=height}
            })
            shell.addView(viewport,LinearLayout.LayoutParams(-1,0,1f))
        }else {
            if(iconStudio)add(shell,kbePreference(this) {
                KbeTheme(material=false) { IconTabs { selectIconTab(it,body,scroll) } }
            })
            shell.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        }
        when(screen){
            SettingsScreen.HOME -> buildOverview(body)
            SettingsScreen.MODULE -> buildModuleCategories(body)
            SettingsScreen.APP -> buildAbout(body)
            SettingsScreen.APP_SETTINGS -> buildSettings(body)
            SettingsScreen.CONTRIBUTORS -> buildContributors(body)
            SettingsScreen.COLORS -> buildIconColorDetails(body)
            SettingsScreen.BLUR -> buildBlurSettings(body)
            SettingsScreen.ICONS -> buildIconSettings(body)
            SettingsScreen.FOLDERS -> folderSection(body)
            SettingsScreen.DOCK -> dockSection(body)
            SettingsScreen.WIDGETS -> buildWidgetSettings(body)
            SettingsScreen.DESKTOP -> desktopDesignerSection(body)
            SettingsScreen.APP_ICONS -> Unit
            SettingsScreen.APP_ICON_EDITOR -> buildAppIconEditor(body)
            SettingsScreen.POSITIONS -> desktopDesignerSection(body)
            SettingsScreen.WALLPAPERS,SettingsScreen.PERSONALIZATION -> buildAppearancePresets(body)
            SettingsScreen.BEHAVIOR -> buildBehaviorSettings(body)
            SettingsScreen.DEVELOPER -> buildDeveloperSettings(body)
            SettingsScreen.ANIMATIONS -> buildAnimationSettings(body)
            SettingsScreen.ICON_STUDIO -> buildIconStudio(body)
            SettingsScreen.WORKSPACE -> buildWorkspaceCategories(body)
        }
        if(!iconStudio && screen.tab==1 && screen !in setOf(SettingsScreen.MODULE,SettingsScreen.WORKSPACE,SettingsScreen.PERSONALIZATION,SettingsScreen.APP_ICONS,SettingsScreen.APP_ICON_EDITOR) &&
            screen!=SettingsScreen.ICON_STUDIO && !(useCoui && screen in setOf(SettingsScreen.DESKTOP,SettingsScreen.POSITIONS)))
            add(body,text(getString(R.string.ui_reset_hold_hint),12f,true),top=20)
        screenHost.addView(shell,FrameLayout.LayoutParams(-1,-1))
        updateScreenInsets()
        val y=scrollOffsets[screen] ?: 0
        scroll.post {scroll.scrollTo(0,y)}
        return shell
    }

    private fun clearPageControls(){
        cancelHolds.toList().forEach {it()}
        cancelHolds.clear()
        gates.clear()
        resets.clear()
        refreshers.clear()
        toggleViews.clear()
        switches.clear()
    }

    @androidx.compose.runtime.Composable
    private fun SubSectionTabs(labels: List<Int>, selectedIndex: Int, onSelect: (Int) -> Unit) {
        SegmentButton(
            items = labels.map { getString(it) },
            selectedIndex = selectedIndex,
            onSelectedIndexChange = onSelect,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            materialEffect = interfaceGlass,
            dragAnimationEnabled = interfaceGlass,
        )
    }

    @androidx.compose.runtime.Composable
    private fun IconTabs(select: (IconTab) -> Unit) =
        SubSectionTabs(IconTab.entries.map { it.label }, iconTab.ordinal) { select(IconTab.entries[it]) }

    @androidx.compose.runtime.Composable
    private fun WidgetTabs(select: (WidgetTab) -> Unit) =
        SubSectionTabs(WidgetTab.entries.map { it.label }, widgetTab.ordinal) { select(WidgetTab.entries[it]) }

    @androidx.compose.runtime.Composable
    private fun FolderTabs(select: (FolderTab) -> Unit) =
        SubSectionTabs(FolderTab.entries.map { it.label }, folderTab.ordinal) { select(FolderTab.entries[it]) }

    private fun rebuildTab(
        body: LinearLayout,
        scroll: androidx.core.widget.NestedScrollView,
        showResetHint: Boolean = false,
        build: (LinearLayout) -> Unit,
    ) {
        clearPageControls()
        visiblePreviews.retainAll { it === appearancePreview }
        body.removeAllViews()
        scroll.scrollTo(0, 0)
        build(body)
        if (showResetHint) add(body, text(getString(R.string.ui_reset_hold_hint), 12f, true), top = 20)
        updateGates()
    }

    private fun selectIconTab(tab:IconTab,body:LinearLayout,scroll:androidx.core.widget.NestedScrollView){
        if(iconTab==tab || settingsBody!==body)return
        iconTab=tab
        rebuildTab(body,scroll,build=::buildIconStudio)
    }

    private fun selectWidgetTab(tab:WidgetTab,body:LinearLayout,scroll:androidx.core.widget.NestedScrollView){
        if(widgetTab==tab || settingsBody!==body)return
        widgetTab=tab
        rebuildTab(body,scroll,showResetHint=true,build=::buildWidgetSettings)
    }

    private fun selectFolderTab(tab:FolderTab,body:LinearLayout,scroll:androidx.core.widget.NestedScrollView){
        if(folderTab==tab || settingsBody!==body)return
        folderTab=tab
        rebuildTab(body,scroll,showResetHint=true,build=::folderSection)
    }

    private fun slideTabs(from:SettingsScreen,to:SettingsScreen,old:View,middle:View?,target:View){
        val pages=buildList {
            add(from.tab to old)
            if(middle!=null)add(SettingsScreen.MODULE.tab to middle)
            add(to.tab to target)
        }
        val surface=color(M.attr.colorSurface)
        for((_,view) in pages){
            view.setBackgroundColor(surface)
            if(view!==target)view.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        screenHost.sliding=true
        moduleRestart?.alpha=0f
        val motion=ValueAnimator.ofFloat(from.tab.toFloat(),to.tab.toFloat()).apply {
            duration=290L
            interpolator=android.view.animation.PathInterpolator(.4f,0f,.2f,1f)
            addUpdateListener {positionTabs(pages,it.animatedValue as Float)}
            addListener(object:android.animation.AnimatorListenerAdapter(){
                override fun onAnimationEnd(animation:android.animation.Animator){
                    target.translationX=0f
                    screenHost.removeView(old)
                    if(middle!=null)screenHost.removeView(middle)
                    screenHost.sliding=false
                    tabMotion=null
                    moduleRestart?.alpha=1f
                    bottomPill?.invalidateBackdrop()
                    val next=queuedTab
                    queuedTab=null
                    if(next!=null && !isDestroyed && navigation.current==to)navigate(next)
                }
            })
        }
        tabMotion=motion
        positionTabs(pages,from.tab.toFloat())
        target.doOnPreDraw {
            // The destination can host a new Compose tree. Let the initial
            // layout draw before starting the clock for the page movement.
            target.postOnAnimation { if(tabMotion===motion)motion.start() }
        }
    }

    private fun positionTabs(pages:List<Pair<Int,View>>,tab:Float){
        val direction=if(screenHost.layoutDirection==View.LAYOUT_DIRECTION_RTL)-1 else 1
        for((index,view) in pages)view.translationX=(index-tab)*screenHost.width*direction
        bottomPill?.invalidateBackdrop()
    }

    private fun resetModuleNavigation(){
        bottomPill?.let {
            it.alpha=1f
            it.isEnabled=true
            if(useCoui)it.visibility=if(rootTab())View.VISIBLE else View.GONE
        }
    }
    private fun updateNavigationPill(){
        if(useCoui)return
        if(bottomPill==null){
            val pill=CouiFloatingNavigationBar(this,
                listOf(R.string.ui_nav_home,R.string.ui_nav_module,R.string.ui_about).map(::getString),
                listOf(R.drawable.ic_nav_home,R.drawable.ic_section_icons,R.drawable.ic_section_info),
                source=if (useCoui) { { if(screenHost.sliding)screenHost else currentScroll } } else null,
                reserveDragRoom = useCoui
            ){index -> navigate(rootTabs[index])}
            val width=minOf(resources.displayMetrics.widthPixels-dp(32),dp(CouiFloatingNavigationBar.THREE_ITEM_WIDTH_DP))
            val hostWidth = if (useCoui) minOf(resources.displayMetrics.widthPixels,
                width + dp(CouiFloatingNavigationBar.DRAG_SIDE_DP * 2)) else width
            val hostHeight = dp(if (useCoui) CouiFloatingNavigationBar.OVERFLOW_HEIGHT_DP else CouiFloatingNavigationBar.HEIGHT_DP)
            page.addView(pill,FrameLayout.LayoutParams(hostWidth,hostHeight,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = navigationPillBottomMargin()
            })
            bottomPill=pill
        }
        bottomPill?.apply {
            val show = navigation.current!=SettingsScreen.APP_ICONS && (!useCoui || rootTab())
            select(navigation.current.tab)
            alpha=1f
            isEnabled=true
            visibility=if(show)View.VISIBLE else View.GONE
        }
        moduleRestart?.let {page.removeView(it)}
        moduleRestart=if(navigation.current.tab==1 && !useCoui && navigation.current!=SettingsScreen.APP_ICONS)restartButton().also {button ->
            page.addView(button,FrameLayout.LayoutParams(dp(56),dp(56),Gravity.BOTTOM or Gravity.START).apply {
                bottomMargin=dp(92);marginStart=dp(20)
            })
        }else null
    }
    private fun category(body:LinearLayout,title:Int,description:Int,screen:SettingsScreen){
        if (useCoui) {
            val tile=card(couiValueRow(getString(title)) { navigate(screen) })
            sectionCards[screen]=tile
            add(body,tile,bottom=12)
            return
        }
        val labels=column().apply {setPadding(dp(20),dp(16),dp(12),dp(16))}
        add(labels,text(getString(title),18f,bold=true))
        add(labels,text(getString(description),13f,true),top=6)
        val line=row()
        line.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        line.addView(text("›",28f,true).apply {gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},LinearLayout.LayoutParams(dp(40),-1))
        val tile=card(line).apply {isClickable=true;isFocusable=true;contentDescription=getString(title)+". "+getString(description);setOnClickListener {haptic(it);navigate(screen)}}
        sectionCards[screen]=tile
        add(body,tile,bottom=12)
    }
    private fun buildModuleCategories(body:LinearLayout){
        val categories=column()
        moduleRow(categories,R.drawable.ic_section_icons,R.string.ui_group_icons,
            R.string.ui_tile_icons_detail,SettingsScreen.ICON_STUDIO,ModuleFeatures.ICONS.takeUnless { useCoui })
        moduleRow(categories,R.drawable.ic_section_desktop,R.string.ui_group_workspace,
            R.string.ui_tile_desktop_detail,SettingsScreen.WORKSPACE,ModuleFeatures.DESKTOP.takeUnless { useCoui })
        moduleRow(categories,R.drawable.ic_module_image,R.string.ui_group_personalization,
            R.string.ui_tile_appearance_detail,SettingsScreen.PERSONALIZATION)
        moduleRow(categories,R.drawable.ic_section_controls,R.string.ui_group_misc,
            R.string.ui_tile_other_detail,SettingsScreen.BEHAVIOR)
        add(body,card(categories))
    }

    private fun moduleRow(parent:LinearLayout,icon:Int,title:Int,description:Int,screen:SettingsScreen,key:String?=null){
        if(useCoui && key==null){
            if(parent.childCount>0)divider(parent)
            val entry=kbePreference(this){ enabled ->
                KbeTheme(interfaceGlass) {
                    ArrowPreference(title=getString(title),summary=getString(description),enabled=enabled,
                        startAction={Icon(ImageVector.vectorResource(icon),null,tint=COUITheme.colorScheme.labelTheme)},
                        onClick={navigate(screen)})
                }
            }
            sectionCards[screen]=entry
            add(parent,entry)
            return
        }
        if(parent.childCount>0)parent.addView(View(this).apply {
            setBackgroundColor(color(M.attr.colorOutlineVariant))
            alpha=if(useCoui) .8f else .55f
        },LinearLayout.LayoutParams(-1,if(useCoui) 1 else dp(1)).apply {marginStart=dp(if(useCoui)56 else 60);marginEnd=dp(16)})
        val label=getString(title)
        val line=row().apply {setPadding(0,0,dp(12),0)}
        val target=row().apply {
            minimumHeight=dp(if(useCoui)56 else 72)
            setPaddingRelative(dp(if(useCoui)16 else 12),dp(if(useCoui)8 else 12),dp(8),dp(if(useCoui)8 else 12))
            rowRipple(this)
            isFocusable=true
            contentDescription="$label. ${getString(description)}"
            setOnClickListener {haptic(it);navigate(screen)}
        }
        sectionCards[screen]=target
        val image=AppCompatImageView(this).apply {
            setImageResource(icon)
            val inset=dp(if(useCoui)0 else 10)
            setPadding(inset,inset,inset,inset)
            imageTintList=ColorStateList.valueOf(if(useCoui)primary else color(M.attr.colorOnSecondaryContainer))
            if (!useCoui) background=GradientDrawable().apply {
                cornerRadius=dp(14).toFloat()
                setColor(color(M.attr.colorSecondaryContainer))
            }
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val tileSize=dp(if(useCoui)24 else 40)
        target.addView(image,LinearLayout.LayoutParams(tileSize,tileSize).apply {marginEnd=dp(if(useCoui)16 else 12)})
        val labels=column()
        add(labels,text(label,16f,bold=!useCoui))
        add(labels,text(getString(description),if(useCoui)13f else 12f,true),top=4)
        target.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        target.addView(AppCompatImageView(this).apply {
            setImageResource(R.drawable.ic_expand_more)
            rotation=if(resources.configuration.layoutDirection==View.LAYOUT_DIRECTION_RTL)90f else -90f
            imageTintList=ColorStateList.valueOf(secondaryText)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(20),dp(20)).apply {marginStart=dp(4)})
        line.addView(target,LinearLayout.LayoutParams(0,-2,1f))
        if(key!=null)line.addView(sectionSwitch(label,key),LinearLayout.LayoutParams(-2,dp(48)))
        parent.addView(line,LinearLayout.LayoutParams(-1,-2))
    }
    private fun addAppearancePreview(shell:LinearLayout,scope:String){
        val grid = couiIconStudio()
        val preview = appearanceSample(scope, grid = grid)
        appearancePreview = preview
        val height = if (grid) (minOf(resources.configuration.screenWidthDp - 32, 440) * .67f).toInt()
            .coerceIn(120, minOf(294, (resources.configuration.screenHeightDp / 2).coerceAtLeast(120)))
            else (resources.configuration.screenHeightDp / 5).coerceIn(112, 156)
        shell.addView(preview, LinearLayout.LayoutParams(-1, dp(height)).apply {
            if (!grid) setMargins(dp(20), dp(4), dp(20), dp(8)) else bottomMargin = dp(16)
        })
    }

    private fun appearanceSample(scope: String, grid: Boolean = false, mode: Int? = null,
        single: Boolean = false, automaticLook: Int? = null): ModuleAppearancePreview {
        val preview = ModuleAppearancePreview(this, prefs, executor, scope, grid, mode, single, automaticLook)
        visiblePreviews.add(preview)
        fun update() = preview.setSource(previewWallpaper, if(scope=="app_icon")emptyList() else if (single) listOf(appPreviewIcon) else previewGlyphs)
        update()
        if (!previewWallpaperLoaded && !previewWallpaperLoading) reloadPreviewWallpaper()
        return preview
    }

    private fun reloadPreviewWallpaper() {
        com.cosmod.launcherglass.util.AutoIconPalette.invalidateWallpaper()
        previewWallpaperRevision++
        if (previewWallpaperLoading || isDestroyed) return
        previewWallpaperLoading = true
        val revision = previewWallpaperRevision
        val needsGlyphs = previewGlyphs.isEmpty()
        executor.execute {
            if(needsGlyphs){
                val samples=runCatching { AppearanceIcons.system(this) }.getOrElse {
                    GlassLogger.e("Preview","Unable to read system icons",it)
                    emptyList()
                }
                runOnUiThread {
                    if(!isDestroyed && previewGlyphs.isEmpty()){
                        previewGlyphs=samples.ifEmpty { listOf(appPreviewIcon) }
                        visiblePreviews.forEach { it.setLoadedSource(previewWallpaper,previewGlyphs,appPreviewIcon) }
                    }
                }
            }
            val image = runCatching { PreviewWallpaper.read(this) }.getOrNull()
            image?.let {com.cosmod.launcherglass.util.AutoIconPalette.useWallpaper(it)}
            runOnUiThread {
                previewWallpaperLoading = false
                if (!isDestroyed) {
                    if (revision == previewWallpaperRevision) {
                        previewWallpaper = image
                        previewWallpaperLoaded = true
                        visiblePreviews.forEach { it.setLoadedSource(image, previewGlyphs, appPreviewIcon) }
                    } else reloadPreviewWallpaper()
                }
            }
        }
    }

    private fun appearanceChoice(label:Int,key:String,options:List<Pair<Int,Int>>):View {
        return labeledChoiceRow(label,options,{number(key)}) { value ->
            if(value!=number(key)){
                save(key,value) { if(key==AutoIconStyle.MATERIAL)putBoolean(AutoIconStyle.BACKGROUND,true) }
                if(key==AutoIconStyle.SOURCE || key==AutoIconStyle.MATERIAL)showPage(modeChange=true)
            }
        }
    }

    private fun labeledChoiceRow(label:Int,options:List<Pair<Int,Int>>,current:()->Int,choose:(Int)->Unit):View =
        kbeChoice(getString(label),options.map { (value,title) -> value to getString(title) },current) { value ->
            if(value!=current()){
                if(navigation.current!=SettingsScreen.ICON_STUDIO)settingsBody?.let {layoutTransition(it)}
                choose(value)
            }
        }

    private fun kbeChoice(label:String,choices:List<Pair<Int,String>>,current:()->Int,
        icon:Int?=null,choose:(Int)->Unit):LinearLayout{
        fun index()=choices.indexOfFirst {it.first==current()}.coerceAtLeast(0)
        var selected by mutableStateOf(index())
        refreshers.add {selected=index()}
        val backdrop=CouiViewBackdrop {screenHost}
        return kbePreference(this) { enabled ->
            KbeTheme(interfaceGlass) {
                val blur=rememberPopupMaterialBlur(backdrop)
                CompositionLocalProvider(LocalPopupMaterialBlur provides blur) {
                    val start: @androidx.compose.runtime.Composable (() -> Unit)? = icon?.let { resource ->
                        { Icon(ImageVector.vectorResource(resource),null,tint=COUITheme.colorScheme.labelTheme) }
                    }
                    WindowDropdownPreference(title=label,items=choices.map {it.second},selectedIndex=selected,
                        enabled=enabled,startAction=start,onSelectedIndexChange={ next ->
                            selected=next
                            choose(choices[next].first)
                            selected=index()
                        })
                }
            }
        }
    }

    private fun buildIconStudio(body:LinearLayout){
        when(iconTab){
            IconTab.DESIGN -> {
                val look=AutoIconStyle.visibleLook(number(AutoIconStyle.LOOK))
                buildIconAppearance(body)
                buildIconSettings(body,includeSize=true)
                if(look!=AutoIconStyle.OFF && bool(AutoIconStyle.DETAILS))buildIconColorDetails(body,look)
                if(look!=AutoIconStyle.OFF &&
                    number(AutoIconStyle.MATERIAL)==AutoIconStyle.CHRISTMAS && android.os.Build.VERSION.SDK_INT>=33)
                    addChristmasSettings(body,::master,collapsible=false)
            }
            IconTab.BLUR -> buildBlurSettings(body)
            IconTab.OTHER -> buildOtherIconSettings(body)
        }
    }

    private fun buildIconAppearance(body:LinearLayout){
        val controls=column()
        val look=AutoIconStyle.visibleLook(number(AutoIconStyle.LOOK))
        val looks=row().apply {gravity=Gravity.TOP;setPaddingRelative(dp(8),0,dp(8),0)}
        for((choice,title) in listOf(AutoIconStyle.OFF to R.string.ui_coui_off,
            AutoIconStyle.DEFAULT to R.string.ui_auto_icons_default,
            AutoIconStyle.CLEAR to R.string.ui_auto_icons_clear,AutoIconStyle.TINTED to R.string.ui_auto_icons_tinted)){
            looks.addView(materialOption(getString(title),choice){
                if(choice!=look){save(AutoIconStyle.LOOK,choice);showPage(modeChange=true)}
            },LinearLayout.LayoutParams(0,-2,1f))
        }
        add(controls,looks,top=12,bottom=8)
        divider(controls)
        if(look==AutoIconStyle.OFF){
            add(body,card(controls))
            return
        }
        val themeKey=AutoIconStyle.themeKey(look)
        val themes=listOf(1,2,0)
        var selectedTheme by mutableStateOf(themes.indexOf(number(themeKey)).coerceAtLeast(0))
        refreshers.add { selectedTheme=themes.indexOf(number(themeKey)).coerceAtLeast(0) }
        val theme=kbePreference(this){ enabled ->
            KbeTheme(interfaceGlass) {
                SegmentButton(
                    items=listOf(getString(R.string.ui_icons_light),getString(R.string.ui_icons_dark),
                        getString(R.string.ui_auto_icons_auto)),
                    selectedIndex=selectedTheme,
                    onSelectedIndexChange={ index ->
                        if(enabled && themes[index]!=number(themeKey)){
                            selectedTheme=index
                            save(themeKey,themes[index])
                        }
                    },
                    modifier=Modifier.fillMaxWidth(),
                    materialEffect=interfaceGlass,dragAnimationEnabled=interfaceGlass,
                )
            }
        }
        add(controls,column().apply {
            setPaddingRelative(dp(16),dp(6),dp(16),dp(8))
            add(this,theme)
        })
        if(look==AutoIconStyle.TINTED){
            divider(controls)
            add(controls,appearanceChoice(R.string.ui_color_palette,AutoIconStyle.SOURCE,listOf(
                0 to R.string.ui_auto_icons_wallpaper,1 to R.string.ui_auto_icons_manual)))
            if(number(AutoIconStyle.SOURCE)==1){
                addColorBands(controls,listOf(AutoIconStyle.HUE,AutoIconStyle.SATURATION,AutoIconStyle.BRIGHTNESS),
                    R.string.ui_custom_background_brightness)
            }
        }
        divider(controls)
        val materials=buildList {
            if(android.os.Build.VERSION.SDK_INT>=33)add(AutoIconStyle.LIQUID to R.string.ui_coui_liquid)
            add(AutoIconStyle.FROSTED to R.string.ui_coui_frosted)
            add(AutoIconStyle.COLOR_ONLY to R.string.ui_mode_color)
            if(android.os.Build.VERSION.SDK_INT>=33)add(AutoIconStyle.CHRISTMAS to R.string.ui_mode_christmas)
        }
        add(controls,appearanceChoice(R.string.ui_material_mode,AutoIconStyle.MATERIAL,materials))
        add(body,card(controls),bottom=12)
    }

    private fun buildOtherIconSettings(body:LinearLayout){
        fun drawerStyle()=when {
            !bool(AutoIconStyle.DRAWER_STYLING) -> 0
            !bool(AutoIconStyle.DRAWER) -> 1
            else -> 2
        }
        val drawer=labeledChoiceRow(R.string.ui_drawer_icon_styling,listOf(
            2 to R.string.ui_drawer_style_match,
            1 to R.string.ui_drawer_style_without_blur,
            0 to R.string.ui_drawer_style_unchanged
        ),::drawerStyle) { style ->
            save(AutoIconStyle.DRAWER_STYLING,style!=0) {
                if(style!=0)putBoolean(AutoIconStyle.DRAWER,style==2)
            }
        }
        settingsGroup(body,drawer,
            switchRow(getString(R.string.ui_icon_weather_snow),AutoIconStyle.ICON_SNOW),
            switchRow(getString(R.string.ui_icon_details),AutoIconStyle.DETAILS))
    }

    private fun buildIconColorDetails(body:LinearLayout,look:Int=AutoIconStyle.visibleLook(number(AutoIconStyle.LOOK))){
        if(look==AutoIconStyle.DEFAULT)return
        val controls=column()
        if(look==AutoIconStyle.CLEAR){
            flatSlider(controls,R.string.ui_custom_background_brightness,AutoIconStyle.CLEAR_COLOR_BRIGHTNESS,
                minimum=-1,neutral=-1)
            flatSlider(controls,R.string.ui_blur_brightness,AutoIconStyle.CLEAR_PLATE_BRIGHTNESS)
        }
        if(controls.childCount>0)divider(controls)
        add(controls,switchRow(getString(R.string.ui_custom_icon_logo_color),AutoIconStyle.LOGO_COLOR))
        val colors=column()
        if(look==AutoIconStyle.CLEAR){
            flatSlider(colors,R.string.ui_custom_logo_brightness,CustomIconTone.CLEAR_BRIGHTNESS)
        }else addColorBands(colors,listOf(CustomIconTone.HUE,CustomIconTone.SATURATION,CustomIconTone.BRIGHTNESS),
            R.string.ui_custom_logo_brightness)
        fun sync(){colors.visibility=if(bool(AutoIconStyle.LOGO_COLOR))View.VISIBLE else View.GONE}
        sync()
        refreshers.add(::sync)
        add(controls,colors)
        gate(controls,::master)
        add(body,card(controls),bottom=12)
    }

    private fun addColorBands(
        parent:LinearLayout,
        keys:List<String>,
        brightnessLabel:Int,
        allowed:(()->Boolean)?=null,
        hueAllowed:(()->Boolean)?=allowed,
    ){
        val labels=listOf(R.string.ui_hue,R.string.ui_saturation,brightnessLabel)
        val values=IntArray(keys.size){number(keys[it])}
        val bands=keys.mapIndexed { index,key ->
            val label=getString(labels[index])
            val control=ColorBand(this,index,compact=true,insetDp=0f).apply { contentDescription=label }
            val item=column()
            add(item,text(label,13f,muted=true).apply { setPaddingRelative(dp(16),dp(4),dp(16),0) })
            add(item, control)
            (control.layoutParams as LinearLayout.LayoutParams).apply { marginStart=dp(16);marginEnd=dp(16) }
            val gateCondition = if (index == 0) hueAllowed else allowed
            if (gateCondition != null) gate(item, gateCondition)
            add(parent, item)
            control
        }
        bands.forEachIndexed { index,control ->
            control.onChange={value,finished ->
                values[index]=value
                if(finished)save(keys[index],value)
                else bands.forEach { it.setColor(values[0],values[1],values[2]) }
            }
        }
        fun sync(){
            if(bands.any { it.isEditing })return
            keys.forEachIndexed { index,key -> values[index]=number(key) }
            bands.forEach { it.setColor(values[0],values[1],values[2]) }
        }
        sync()
        refreshers.add(::sync)
    }

    private fun materialOption(label: String, automaticLook: Int, select: () -> Unit): View {
        val tile = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true
            contentDescription = label
            rowRipple(this)
            setOnClickListener { haptic(it); select() }
        }
        val previewSize = dp(((resources.configuration.screenWidthDp - 88) / 4).coerceIn(28,52))
        val preview = appearanceSample("icons", single = true, automaticLook = automaticLook)
        val border = GradientDrawable().apply { cornerRadius = dp(16).toFloat() }
        val holder = FrameLayout(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            foreground = border
            addView(preview, FrameLayout.LayoutParams(previewSize, previewSize, Gravity.CENTER))
        }
        tile.addView(holder, LinearLayout.LayoutParams(previewSize + dp(6), previewSize + dp(6)))
        val title = text(label, 12f, muted = true).apply {
            gravity = Gravity.CENTER
            setPaddingRelative(dp(2), 0, dp(2), 0)
        }
        add(tile, title, top = 5)
        val refresh = {
            val selected = automaticLook==AutoIconStyle.visibleLook(number(AutoIconStyle.LOOK))
            tile.isSelected = selected
            border.setStroke(dp(2), if (selected) primary else Color.TRANSPARENT)
            title.setTextColor(if (selected) onSurface else secondaryText)
        }
        refresh()
        refreshers.add(refresh)
        return tile
    }

    private fun couiValueRow(label: String, value: TextView? = null, dropdown: Boolean = false,
        icon: Int? = null, action: (View) -> Unit) =
        couiValueRow(text(label, 16f), value, dropdown, icon, action)

    private fun couiValueRow(label: TextView, value: TextView? = null, dropdown: Boolean = false,
        icon: Int? = null, action: (View) -> Unit): LinearLayout {
        var title by mutableStateOf(label.text.toString())
        var endValue by mutableStateOf(value?.text?.toString())
        label.doAfterTextChanged { title=it.toString() }
        value?.doAfterTextChanged { endValue=it.toString() }
        lateinit var host:KbePreferenceView
        host=kbePreference(this){ enabled ->
            KbeTheme(interfaceGlass) {
                val start: @androidx.compose.runtime.Composable (() -> Unit)? = icon?.let { resource ->
                    { Icon(ImageVector.vectorResource(resource),null,tint=COUITheme.colorScheme.labelTheme) }
                }
                val choose={ action(host) }
                val end: @androidx.compose.runtime.Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                    endValue?.let { Text(it,color=COUITheme.colorScheme.labelTertiary,style=COUITheme.textStyles.bodyM) }
                    if(dropdown)Icon(ImageVector.vectorResource(R.drawable.ic_expand_more),null,
                        tint=COUITheme.colorScheme.labelSecondary)
                }
                if(dropdown)BasicComponent(title=title,startAction=start,endActions=end,enabled=enabled,onClick=choose)
                else {
                    val colors=if(label.currentTextColor==onSurface)
                        io.github.suqi8.coui.kmp.basic.BasicComponentDefaults.titleColor()
                    else io.github.suqi8.coui.kmp.basic.BasicComponentDefaults.titleColor(
                        color=androidx.compose.ui.graphics.Color(label.currentTextColor))
                    ArrowPreference(title=title,titleColor=colors,startAction=start,endActions=end,enabled=enabled,onClick=choose)
                }
            }
        }
        return host
    }

    private fun couiPopup(anchor: View, options: List<Pair<Int, String>>, selected: Int, choose: (Int) -> Unit) {
        activePopup?.dismissImmediately()
        val popup = CouiGlassPopup(this, { screenHost }, options, selected, choose)
        activePopup = popup
        popup.setOnDismissListener { if (activePopup === popup) activePopup = null }
        popup.show(anchor)
    }
    private fun buildWorkspaceCategories(body:LinearLayout){
        if (useCoui) {
            add(body,card(switchRow(getString(R.string.ui_group_workspace),ModuleFeatures.DESKTOP)),bottom=12)
            val layout=column()
            workspaceEntry(layout,R.string.ui_desktop_title,R.string.ui_nav_desktop_hint,SettingsScreen.DESKTOP) {bool(ModuleFeatures.LAYOUT)}
            workspaceEntry(layout,R.string.ui_desktop_app_icons,R.string.ui_desktop_app_icons_hint,SettingsScreen.APP_ICONS)
            workspaceEntry(layout,R.string.ui_nav_dock,R.string.ui_nav_dock_hint,SettingsScreen.DOCK) {bool(SettingsProvider.KEY_DOCK_ENABLED)}
            workspaceEntry(layout,R.string.ui_nav_folders,R.string.ui_nav_folders_hint,SettingsScreen.FOLDERS) {bool(SettingsProvider.KEY_FOLDER_BLUR_ENABLED)}
            add(body,card(layout),bottom=12)
            val appearance=column()
            workspaceEntry(appearance,R.string.ui_widgets,R.string.ui_nav_widgets_hint,SettingsScreen.WIDGETS) {bool(SettingsProvider.KEY_PHOTO_WIDGET_BLUR)}
            workspaceEntry(appearance,R.string.ui_app_animation_title,R.string.ui_nav_animation_short,
                SettingsScreen.ANIMATIONS) {bool(SettingsProvider.KEY_APP_WINDOW_TILT)}
            add(body,card(appearance),bottom=12)
            return
        }
        val content=column()
        moduleRow(content,R.drawable.ic_nav_home,R.string.ui_desktop_title,R.string.ui_nav_desktop_hint,SettingsScreen.DESKTOP,ModuleFeatures.LAYOUT)
        moduleRow(content,R.drawable.ic_nav_module,R.string.ui_desktop_app_icons,R.string.ui_desktop_app_icons_hint,SettingsScreen.APP_ICONS)
        moduleRow(content,R.drawable.ic_module_dock,R.string.ui_nav_dock,R.string.ui_nav_dock_hint,SettingsScreen.DOCK,SettingsProvider.KEY_DOCK_ENABLED)
        moduleRow(content,R.drawable.ic_module_motion,R.string.ui_app_animation_title,R.string.ui_nav_animation_short,SettingsScreen.ANIMATIONS,SettingsProvider.KEY_APP_WINDOW_TILT)
        moduleRow(content,R.drawable.ic_module_image,R.string.ui_widgets,R.string.ui_nav_widgets_hint,SettingsScreen.WIDGETS)
        moduleRow(content,R.drawable.ic_module_folder,R.string.ui_nav_folders,R.string.ui_nav_folders_hint,SettingsScreen.FOLDERS,SettingsProvider.KEY_FOLDER_BLUR_ENABLED)
        add(body,card(content))
    }

    private fun workspaceEntry(parent:LinearLayout,title:Int,hint:Int,screen:SettingsScreen,enabled:(()->Boolean)?=null) {
        if(parent.childCount>0)divider(parent)
        val entry = row().apply {
            minimumHeight=dp(64)
            setPaddingRelative(dp(16),dp(16),dp(16),dp(16))
            rowRipple(this)
            isFocusable = true
            setOnClickListener { haptic(it); navigate(screen) }
        }
        val icon=when(screen){
            SettingsScreen.DESKTOP,SettingsScreen.POSITIONS -> R.drawable.ic_section_desktop
            SettingsScreen.APP_ICONS -> R.drawable.ic_module_app_icons
            SettingsScreen.DOCK -> R.drawable.ic_module_dock
            SettingsScreen.FOLDERS -> R.drawable.ic_module_folder
            SettingsScreen.WIDGETS -> R.drawable.ic_section_widgets
            SettingsScreen.ANIMATIONS -> R.drawable.ic_module_motion
            else -> null
        }
        icon?.let { iconId ->
            entry.addView(AppCompatImageView(this).apply {
                setImageResource(iconId)
                imageTintList=ColorStateList.valueOf(primary)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },LinearLayout.LayoutParams(dp(24),dp(24)).apply {marginEnd=dp(16)})
        }
        entry.addView(column().apply {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            add(this,text(getString(title),16f))
            add(this,text(getString(hint),13f,muted=true),top=3)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val status = text("", 13f, muted = true)
        if(enabled!=null)entry.addView(status,LinearLayout.LayoutParams(-2,-2).apply {marginStart=dp(8)})
        entry.addView(AppCompatImageView(this).apply {
            setImageResource(R.drawable.ic_expand_more)
            rotation = if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) 90f else -90f
            imageTintList = ColorStateList.valueOf(secondaryText)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(8) })
        fun update() {
            val state=enabled?.let {bool(ModuleFeatures.DESKTOP) && it()}
            status.text=if(state==false)getString(R.string.ui_state_off)else ""
            entry.contentDescription=listOfNotNull(getString(title),getString(hint),
                state?.let {getString(if(it)R.string.ui_state_on else R.string.ui_state_off)}).joinToString(". ")
        }
        update()
        refreshers.add(::update)
        sectionCards[screen]=entry
        add(parent, entry)
    }

    private fun sectionEntry(title:Int,screen:SettingsScreen,icon:Int?=null):View =
        couiValueRow(getString(title),icon=icon) { navigate(screen) }.also {sectionCards[screen]=it}
    private fun buildAppearancePresets(body:LinearLayout){
        val material=CouiViewBackdrop { null }
        val actions=row()
        for((label,action) in listOf(
            R.string.ui_save_preset to ::nameAppearancePreset,
            R.string.ui_import_settings to ::choosePreset)){
            actions.addView(CouiPresetButton(this,getString(label),material) {
                haptic(actions);action()
            },LinearLayout.LayoutParams(0,-2,1f).apply {if(label!=R.string.ui_save_preset)marginStart=dp(8)})
        }
        add(body,actions,bottom=16)
        groupHeading(body,R.string.ui_presets)
        val list=column()
        appearanceList=list
        add(body,list)
        refreshAppearancePresets()
    }

    private fun refreshAppearancePresets(){
        val list=appearanceList ?: return
        executor.execute {
            val entries=appearancePresets.entries()
            runOnUiThread {
                if(isDestroyed || appearanceList!==list)return@runOnUiThread
                list.removeAllViews()
                if(entries.isEmpty()){
                    add(list,text(getString(R.string.ui_presets_empty),14f,muted=true).apply {
                        setPaddingRelative(dp(16),dp(8),dp(16),dp(8))
                    })
                }else {
                    val material=CouiViewBackdrop { null }
                    entries.forEach { add(list,appearancePresetCard(it,material),bottom=12) }
                }
            }
        }
    }

    private fun appearancePresetCard(preset:AppearancePresets.Entry,material:CouiViewBackdrop):View {
        val content=row().apply {setPaddingRelative(dp(16),dp(16),dp(16),dp(16))}
        preset.preview?.let { bitmap ->
            val previewWidth=dp(68)
            val previewHeight=(previewWidth*bitmap.height.toFloat()/bitmap.width).roundToInt().coerceIn(dp(52),dp(184))
            val image=ImageView(this).apply {
                scaleType=ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bitmap)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                ContinuousOutline.apply(this){dp(14).toFloat()}
                clipToOutline=true
            }
            content.addView(image,LinearLayout.LayoutParams(previewWidth,previewHeight).apply {marginEnd=dp(16)})
        }
        val copy=column()
        add(copy,text(preset.name,16f,bold=true))
        add(copy,text(formatPresetDate(preset.modified),12f,muted=true),top=4)
        val actions=row()
        val buttons=listOf(
            Triple(R.drawable.ic_export_preset,getString(R.string.ui_export_preset_named,preset.name), {exportAppearancePreset(preset)}),
            Triple(R.drawable.ic_delete_preset,getString(R.string.ui_delete_preset_named,preset.name), {deleteAppearancePreset(preset)}))
        for((icon,label,action) in buttons){
            actions.addView(CouiMaterialIconButton(this,onSurface,material,forceDark=false).apply {
                setImageDrawable(getDrawable(icon))
                contentDescription=label
                setOnClickListener {haptic(it);action()}
            },LinearLayout.LayoutParams(dp(48),dp(48)).apply {if(icon==R.drawable.ic_delete_preset)marginStart=dp(4)})
        }
        add(copy,actions,top=4)
        add(copy,CouiPresetButton(this,getString(R.string.ui_apply_preset),material) {
            haptic(copy)
            confirmAppearancePreset(preset)
        })
        content.addView(copy,LinearLayout.LayoutParams(0,-2,1f))
        return card(content)
    }

    private fun exportAppearancePreset(preset:AppearancePresets.Entry){
        pendingPresetExport=preset.id
        val filename=preset.name.map { char -> if(char in "/\\<>:\"|?*" || char.isISOControl()) '_' else char }.joinToString("")
        try {exportSettings.launch("CherryPick-$filename.zip")}
        catch(_:ActivityNotFoundException){
            pendingPresetExport=null
            presetToast(R.string.ui_file_picker_error)
        }
    }

    private fun deleteAppearancePreset(preset:AppearancePresets.Entry){
        MaterialAlertDialogBuilder(this).setTitle(R.string.ui_delete_preset)
            .setMessage(getString(R.string.ui_delete_preset_confirmation,preset.name))
            .setNegativeButton(R.string.ui_cancel,null)
            .setPositiveButton(R.string.ui_delete_preset){_,_ ->
                runPresetOperation {
                    appearancePresets.delete(preset.id)
                    runOnUiThread { if(!isDestroyed)refreshAppearancePresets() }
                }
            }.show()
    }

    private fun formatPresetDate(time:Long)=java.text.DateFormat.getDateTimeInstance(
        java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT,resources.configuration.locales[0]).format(java.util.Date(time))

    private fun nameAppearancePreset(){
        if(savingAppearance)return
        val field=EditText(this).apply {
            isSingleLine=true
            hint=getString(R.string.ui_preset_name)
            filters=arrayOf(android.text.InputFilter.LengthFilter(AppearancePresets.NAME_LENGTH))
            setText(formatPresetDate(System.currentTimeMillis()))
            selectAll()
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.ui_save_preset)
            .setView(column().apply {setPaddingRelative(dp(20),dp(6),dp(20),0);add(this,field)})
            .setNegativeButton(R.string.ui_cancel,null)
            .setPositiveButton(R.string.ui_save_preset){_,_ ->
                saveAppearancePreset(field.text.toString().trim().ifEmpty {formatPresetDate(System.currentTimeMillis())})
            }.show()
    }

    private fun buildOverview(body:LinearLayout){
        val hero=column().apply {
            gravity=Gravity.CENTER
            setPadding(dp(20),dp(26),dp(20),dp(24))
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(color(M.attr.colorSurfaceContainerHigh),color(M.attr.colorSurfaceContainerLow)))
            addView(AppCompatImageView(context).apply {
                setImageResource(R.mipmap.ic_launcher)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },LinearLayout.LayoutParams(dp(72),dp(72)))
            add(this,text(getString(R.string.app_name),23f,bold=true).apply {gravity=Gravity.CENTER},top=8)
            add(this,text("v${BuildConfig.VERSION_NAME}",13f,muted=true).apply {gravity=Gravity.CENTER},top=4)
        }
        add(body,card(hero),bottom=16)
        groupHeading(body,R.string.ui_module)
        val status=row().apply { setPaddingRelative(dp(16),dp(16),dp(16),dp(16)) }
        val dot=View(this).apply {
            background=GradientDrawable().apply { shape=GradientDrawable.OVAL; setColor(primary) }
        }
        status.addView(dot,LinearLayout.LayoutParams(dp(10),dp(10)).apply {marginEnd=dp(12)})
        statusDot=dot
        val labels=column()
        lsposedText=text("LSPosed",13f,muted=true).also {add(labels,it)}
        statusText=text(getString(R.string.ui_cherrypick_disabled),16f,bold=true).also {add(labels,it,top=4)}
        statusHint=text("",13f,muted=true).apply {visibility=View.GONE}.also {add(labels,it,top=4)}
        status.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        val launcher=column()
        add(launcher,status)
        divider(launcher)
        add(launcher,couiValueRow(getString(R.string.ui_restart_launcher),icon=R.drawable.ic_nav_home,action=::restart))
        add(body,card(launcher),bottom=12)
        val warning=column().apply {setPadding(dp(16),dp(16),dp(16),dp(16))}
        add(warning,text(getString(R.string.ui_flux_only_title),16f,bold=true).apply {setTextColor(Color.WHITE)})
        add(warning,text(getString(R.string.ui_flux_only_warning),14f).apply {setTextColor(Color.WHITE)},top=6)
        fluxWarning=card(warning).apply {setCardBackgroundColor(fluxWarningRed)}.also {add(body,it,bottom=12)}
        updateFluxWarning()

        groupHeading(body,R.string.ui_device,top=4)
        settingsGroup(body,
            informationRow(getString(R.string.ui_device),android.os.Build.MODEL),
            informationRow("Android","${android.os.Build.VERSION.RELEASE} · API ${android.os.Build.VERSION.SDK_INT}"),
            informationRow(getString(R.string.ui_firmware),android.os.Build.DISPLAY))
    }

    private fun buildAbout(body:LinearLayout){
        val module=switchRow(getString(R.string.ui_module),SettingsProvider.KEY_ENABLED)
        moduleToggle=module
        settingsGroup(body,module,sectionEntry(R.string.ui_settings,SettingsScreen.APP_SETTINGS,R.drawable.ic_settings),
            sectionEntry(R.string.ui_credits_title,SettingsScreen.CONTRIBUTORS,R.drawable.ic_section_people))

        val report=text(getString(R.string.ui_logs),16f)
        settingsGroup(body,
            couiValueRow("Telegram",icon=R.drawable.ic_telegram) {openTelegram()},
            couiValueRow(getString(R.string.ui_source_code),icon=R.drawable.ic_section_code) {
                openCredit("https://github.com/immorgue/CherryPick-Icons")
            },
            couiValueRow(report,icon=R.drawable.ic_section_document) {shareReport(it,report)})
        settingsGroup(body,
            informationRow(getString(R.string.ui_version),"${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"),
            couiValueRow(getString(R.string.ui_support_project),icon=R.drawable.ic_app_icon_preset) {openSupport()})
    }

    private fun buildContributors(body:LinearLayout){
        val credits=listOf(
            "@immorgue" to "https://t.me/naten_e_mire",
            "PixelLauncherEnhanced · Mahmud0808" to "https://github.com/Mahmud0808/PixelLauncherEnhanced",
            "@anime_killer2009" to "https://t.me/anime_killer2009",
            "OFlow" to "https://github.com/Kostubet/OFlow",
            "Kostubet Topics" to "https://t.me/KostubetTopics",
            getString(R.string.ui_ios_animation_author) to "https://t.me/bazik1337")
        settingsGroup(body,*credits.map { (name,url) -> couiValueRow(name) {openCredit(url)} }.toTypedArray())
    }

    private fun settingsGroup(body:LinearLayout,vararg rows:View){
        val group=column()
        rows.forEachIndexed { index,entry ->
            if(index>0)divider(group)
            add(group,entry)
        }
        add(body,card(group),bottom=12)
    }

    private fun informationRow(label:String,value:String)=row().apply {
        minimumHeight=dp(52)
        setPaddingRelative(dp(16),dp(10),dp(16),dp(10))
        addView(text(label,16f),LinearLayout.LayoutParams(0,-2,1f))
        addView(text(value,14f,muted=true).apply {
            gravity=Gravity.END
            setPaddingRelative(dp(12),0,0,0)
        },LinearLayout.LayoutParams(0,-2,1.3f))
    }

    private fun buildBlurSettings(body:LinearLayout,detailed:Boolean=bool(AutoIconStyle.DETAILS)){
        val material=number(AutoIconStyle.MATERIAL)
        val christmas=material==AutoIconStyle.CHRISTMAS && android.os.Build.VERSION.SDK_INT>=33
        val bloom=column()
        flatSlider(bloom,R.string.ui_bloom_strength,AutoIconStyle.BLOOM_STRENGTH)
        flatSlider(bloom,R.string.ui_bloom_spread,AutoIconStyle.BLOOM_SPREAD)
        divider(bloom)
        add(bloom,appearanceChoice(R.string.ui_bloom_layer,AutoIconStyle.BLOOM_LAYER,listOf(
            AutoIconStyle.BLOOM_WALLPAPER to R.string.ui_auto_icons_wallpaper,
            AutoIconStyle.BLOOM_SHADER to R.string.ui_bloom_shader,
            AutoIconStyle.BLOOM_BOTH to R.string.ui_bloom_both)))
        gate(bloom,::master)
        addIconSettingsGroup(body,R.string.ui_christmas_bloom,bloom) {
            if(AutoIconStyle.effectiveBloom(number(AutoIconStyle.BLOOM_STRENGTH),
                    number(AutoIconStyle.BLOOM_SPREAD))==0)getString(R.string.ui_effect_disabled) else null
        }
        if(material==AutoIconStyle.COLOR_ONLY)return
        if(christmas && navigation.current==SettingsScreen.BLUR)addChristmasSettings(body,::master,collapsible=false)
        val controls=column()
        val background=AutoIconStyle.BACKGROUND
        val tone=AutoIconStyle.TONE
        val developer=bool(SettingsProvider.KEY_DEVELOPER_MODE)
        if(christmas)add(controls,switchRow(getString(R.string.ui_christmas_blur),AutoIconStyle.CHRISTMAS_BLUR))
        flatSlider(controls,R.string.ui_blur_radius,
            if(christmas)AutoIconStyle.CHRISTMAS_BLUR_RADIUS else AutoIconStyle.BLUR_RADIUS,maximum=50,suffix="",
            parentKey=if(christmas)AutoIconStyle.CHRISTMAS_BLUR else background,
            groupKey=if(christmas)null else AutoIconStyle.BLUR,showSavedWhenOff=christmas)
        if(detailed){
            if(developer)flatSlider(controls,R.string.ui_blur_quality,SettingsProvider.KEY_BLUR_QUALITY,
                hint=R.string.ui_blur_quality_hint,parentKey=background)
            flatSlider(controls,R.string.ui_plate_opacity,AutoIconStyle.OPACITY,minimum=-1,neutral=-1,
                hint=R.string.ui_plate_opacity_hint,parentKey=background,groupKey=tone)
            flatSlider(controls,R.string.ui_blur_saturation,AutoIconStyle.PLATE_SATURATION,
                maximum=200,neutral=100,hint=R.string.ui_blur_saturation_hint,parentKey=background,groupKey=tone)
            flatSlider(controls,R.string.ui_blur_vibrancy,AutoIconStyle.BACKDROP_VIBRANCY,
                maximum=200,neutral=100,hint=R.string.ui_blur_vibrancy_hint,parentKey=background,groupKey=tone)
        }
        flatSlider(controls,R.string.ui_blur_brightness,
            if(christmas)AutoIconStyle.CHRISTMAS_BLUR_LIGHTENING else AutoIconStyle.BLUR_LIGHTENING,neutral=50,
            hint=R.string.ui_blur_lightening_hint,parentKey=background,groupKey=tone)
        if(android.os.Build.VERSION.SDK_INT>=33 && material==AutoIconStyle.LIQUID){
            val optics=buildList {
                add(R.string.ui_liquid_width to AutoIconStyle.EDGE_WIDTH)
                add(R.string.ui_liquid_distortion to AutoIconStyle.REFRACTION)
                if(developer && bool(SettingsProvider.KEY_AUTO_EDGE_HIGHLIGHT)){
                    add(R.string.ui_kyant_highlight to AutoIconStyle.EDGE_HIGHLIGHT)
                }
                if(detailed){
                    add(R.string.ui_kyant_dispersion to AutoIconStyle.DISPERSION)
                    add(R.string.ui_kyant_vibrancy to AutoIconStyle.LENS_VIBRANCY)
                }
            }
            for((label,key) in optics){
                flatSlider(controls,label,key,maximum=AutoIconStyle.range(key).last,
                    neutral=if(key==AutoIconStyle.LENS_VIBRANCY)100 else 0,parentKey=background)
            }
        }
        if(detailed && developer && android.os.Build.VERSION.SDK_INT>=33 && (christmas || material==AutoIconStyle.LIQUID))
            flatSlider(controls,R.string.ui_blur_transparency_experiment,AutoIconStyle.TRANSPARENCY,
                hint=R.string.ui_blur_transparency_experiment_hint,parentKey=background)
        flatSlider(controls,R.string.ui_folder_blur,AutoIconStyle.FOLDER_ICONS,maximum=1,
            hint=R.string.ui_folder_blur_description,parentKey=background,groupKey=AutoIconStyle.LOCATIONS)
        gate(controls,::master)
        addIconSettingsGroup(body,R.string.ui_background_blur,controls)
    }

    private fun addChristmasSettings(body:LinearLayout,allowed:()->Boolean,collapsible:Boolean=true){
        val controls=column()
        flatSlider(controls,R.string.ui_christmas_frost_amount,AutoIconStyle.CHRISTMAS_FROST_AMOUNT)
        flatSlider(controls,R.string.ui_christmas_frost,AutoIconStyle.CHRISTMAS_FROST)
        flatSlider(controls,R.string.ui_christmas_cracks,AutoIconStyle.CHRISTMAS_CRACKS)
        flatSlider(controls,R.string.ui_christmas_crack_transparency,AutoIconStyle.CHRISTMAS_CRACK_TRANSPARENCY)
        flatSlider(controls,R.string.ui_christmas_rim_amount,AutoIconStyle.CHRISTMAS_RIM_AMOUNT)
        flatSlider(controls,R.string.ui_christmas_rim,AutoIconStyle.CHRISTMAS_RIM)
        flatSlider(controls,R.string.ui_christmas_refraction,AutoIconStyle.CHRISTMAS_REFRACTION)
        divider(controls)
        add(controls,text(getString(R.string.ui_christmas_color),16f).apply {
            setPaddingRelative(dp(16),dp(14),dp(16),dp(6))
        })
        addColorBands(controls,listOf(AutoIconStyle.CHRISTMAS_HUE,AutoIconStyle.CHRISTMAS_SATURATION,
            AutoIconStyle.CHRISTMAS_BRIGHTNESS),R.string.ui_brightness)
        divider(controls)
        add(controls,actionButton().apply {
            text=getString(R.string.ui_christmas_regenerate)
            setIconResource(R.drawable.ic_restart)
            setOnClickListener {
                haptic(it)
                val previous=number(AutoIconStyle.CHRISTMAS_SEED)
                val advance=kotlin.random.Random.nextInt(1,Int.MAX_VALUE)
                save(AutoIconStyle.CHRISTMAS_SEED,((previous.toLong()+advance)%Int.MAX_VALUE).toInt())
            }
        },top=8,bottom=8)
        gate(controls,allowed)
        if(collapsible)addSettingsDisclosure(body,R.string.ui_mode_christmas,controls)
        else addIconSettingsGroup(body,R.string.ui_mode_christmas,controls)
    }

    private fun buildIconSettings(body:LinearLayout,includeSize:Boolean=false){
        val controls=column()
        if(includeSize){
            val range=DesktopSizing.ranges.getValue(DesktopSizing.ICON_SCALE)
            val size=slider(getString(R.string.ui_coui_icon_size),DesktopSizing.ICON_SCALE,
                range.first,range.last,"%",restore=true)
            gate(size){master() && bool(ModuleFeatures.DESKTOP) && bool(ModuleFeatures.LAYOUT)}
            add(controls,size)
        }
        val design=SettingsProvider.KEY_DESIGN_ENABLED
        val christmas=number(AutoIconStyle.MATERIAL)==AutoIconStyle.CHRISTMAS
        val legacyEdge=bool(SettingsProvider.KEY_DEVELOPER_MODE) && bool(SettingsProvider.KEY_LEGACY_GLASS_EDGE)
        val effects=mutableListOf<Pair<String,String>>()
        fun effectSlider(label:Int,key:String,group:String){
            effects.add(key to group)
            flatSlider(controls,label,key,parentKey=design,groupKey=group)
        }
        if(!christmas && legacyEdge)effectSlider(R.string.ui_contour_opacity,SettingsProvider.KEY_STROKE_OPACITY,
            SettingsProvider.KEY_ICON_STROKE)
        effectSlider(R.string.ui_logo_outline_opacity,SettingsProvider.KEY_GLYPH_STROKE_OPACITY,
            SettingsProvider.KEY_GLYPH_STROKE)
        flatSlider(controls,R.string.ui_logo_outline_width,SettingsProvider.KEY_GLYPH_STROKE_WIDTH,
            parentKey=design,groupKey=SettingsProvider.KEY_GLYPH_STROKE,showSavedWhenOff=true)
        flatSlider(controls,R.string.ui_logo_outline_brightness,SettingsProvider.KEY_GLYPH_STROKE_BRIGHTNESS,
            parentKey=design,groupKey=SettingsProvider.KEY_GLYPH_STROKE,showSavedWhenOff=true)
        effectSlider(R.string.ui_logo_bottom_shade,SettingsProvider.KEY_GLYPH_BOTTOM_SHADE,
            SettingsProvider.KEY_GLYPH_BOTTOM_SHADE_ENABLED)
        effectSlider(R.string.ui_logo_shadow_opacity,SettingsProvider.KEY_SHADOW_OPACITY,
            SettingsProvider.KEY_GLYPH_SHADOW)
        if(!christmas)effectSlider(R.string.ui_depth_strength,SettingsProvider.KEY_GRADIENT_OPACITY,
            SettingsProvider.KEY_VOLUME_ENABLED)
        gate(controls,::master)
        addIconSettingsGroup(body,R.string.ui_icon_design,controls) {
            val active=bool(design) && effects.any { (key,group) -> bool(group) && number(key)>0 }
            if(active)null else getString(R.string.ui_effect_disabled)
        }
        if (!christmas) addEdgeControls(body, EdgeSettings.SURFACE_ICONS, ::master)
    }

    private fun addEdgeControls(
        body: LinearLayout,
        surface: Int,
        allowed: () -> Boolean,
        visible: () -> Boolean = { true },
    ) {
        fun key(field: String) = EdgeSettings.key(surface, field)
        fun legacyActive() = bool(SettingsProvider.KEY_DEVELOPER_MODE) && bool(SettingsProvider.KEY_LEGACY_GLASS_EDGE)
        val holder = column()
        fun syncVisibility() {
            holder.visibility = if (visible() && !legacyActive()) View.VISIBLE else View.GONE
        }
        syncVisibility()
        refreshers.add(::syncVisibility)

        val edgeControls = column()
        val edgeEnabled = { allowed() && bool(key("enabled")) }
        add(edgeControls, switchRow(getString(R.string.edge_title), key("enabled")))
        val edgeDetails = column()
        divider(edgeDetails)
        flatSlider(edgeDetails, R.string.edge_strength, key("strength"))
        flatSlider(edgeDetails, R.string.ui_edge_direction, key("direction"), maximum = 360, suffix = "°", hint = R.string.ui_edge_direction_hint)
        flatSlider(edgeDetails, R.string.edge_width, key("width"))
        flatSlider(edgeDetails, R.string.ui_edge_softness, key("softness"))
        flatSlider(edgeDetails, R.string.ui_edge_spread, key("spread"), maximum = EdgeSettings.MAX_SPREAD)
        gate(edgeDetails, edgeEnabled)
        add(edgeControls, edgeDetails)
        gate(edgeControls, allowed)
        addSettingsDisclosure(holder, R.string.edge_title, edgeControls)

        val darkControls = column()
        val darkEnabled = { allowed() && bool(key("dark_enabled")) }
        add(darkControls, switchRow(getString(R.string.ui_dark_contour), key("dark_enabled")))
        val darkDetails = column()
        val format = java.text.NumberFormat.getNumberInstance(resources.configuration.locales[0])
        divider(darkDetails)
        flatSlider(darkDetails, R.string.ui_dark_contour_strength, key("dark_opacity"))
        flatSlider(
            darkDetails, R.string.ui_dark_contour_width, key("dark_width_qdp"),
            minimum = 1, maximum = EdgeSettings.MAX_DARK_QUARTERS, suffix = " dp",
            formatter = { width -> format.format(width * .25) + " dp" },
        )
        flatSlider(darkDetails, R.string.ui_dark_contour_softness, key("dark_softness"))
        divider(darkDetails)
        add(darkDetails, switchRow(getString(R.string.ui_dark_contour_overlap), key(EdgeSettings.DARK_OVERLAP)))
        gate(darkDetails, darkEnabled)
        add(darkControls, darkDetails)
        gate(darkControls, allowed)
        addSettingsDisclosure(holder, R.string.ui_dark_contour, darkControls)

        add(body, holder)
    }

    private fun addIconSettingsGroup(body:LinearLayout,title:Int,controls:LinearLayout,status:(() -> String?)?=null){
        val group=column()
        val heading=row().apply {
            setPaddingRelative(dp(16),dp(14),dp(16),dp(10))
            addView(text(getString(title),16f,bold=true).apply { isAccessibilityHeading=true },
                LinearLayout.LayoutParams(0,-2,1f))
        }
        if(status!=null){
            val value=text("",13f,muted=true)
            fun sync(){
                val label=status()
                value.text=label.orEmpty()
                value.visibility=if(label==null)View.GONE else View.VISIBLE
            }
            heading.addView(value)
            sync()
            refreshers.add(::sync)
        }
        add(group,heading)
        divider(group)
        add(group,controls)
        add(body,card(group),bottom=12)
    }

    private fun addSettingsDisclosure(body:LinearLayout,title:Int,controls:LinearLayout,toggle:View?=null,
        status:(() -> String?)?=null) {
        val group=column()
        val name=getString(title)
        val label=text(name,16f,bold=true).apply { isAccessibilityHeading=true }
        val statusView=status?.let {
            text("",13f,muted=true).apply {
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                maxLines=1
            }
        }
        val arrow=AppCompatImageView(this).apply {
            setImageResource(R.drawable.ic_expand_more)
            imageTintList=ColorStateList.valueOf(secondaryText)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val header=row()
        fun updateState(expanded:Boolean){
            val value=status?.invoke()
            statusView?.apply {
                text=value.orEmpty()
                visibility=if(value==null)View.GONE else View.VISIBLE
            }
            val state=getString(if(expanded)R.string.ui_collapse else R.string.ui_expand)
            header.stateDescription=if(value==null)state else "$value, $state"
        }
        if(status!=null)refreshers.add {updateState(title in expandedSettingsSections)}
        fun update(animate:Boolean){
            val expanded=title in expandedSettingsSections
            val rotation=if(expanded)180f else 0f
            if(animate)arrow.animate().rotation(rotation).setDuration(340L).setInterpolator(disclosureTiming).start()
            else arrow.rotation=rotation
            updateState(expanded)
            controls.importantForAccessibility=if(expanded)View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if(animate && ValueAnimator.areAnimatorsEnabled())reveal(controls,expanded)
            else controls.visibility=if(expanded)View.VISIBLE else View.GONE
        }
        add(group,header.apply {
            minimumHeight=dp(48)
            setPaddingRelative(dp(16),0,dp(16),0)
            isFocusable=true
            contentDescription=name
            rowRipple(this)
            if(statusView==null)addView(label,LinearLayout.LayoutParams(0,-2,1f))
            else addView(row().apply {
                addView(label,LinearLayout.LayoutParams(-2,-2))
                addView(statusView,LinearLayout.LayoutParams(-2,-2).apply {marginStart=dp(8)})
            },LinearLayout.LayoutParams(0,-2,1f))
            toggle?.let { addView(it) }
            addView(arrow,LinearLayout.LayoutParams(dp(20),dp(20)).apply {if(toggle!=null)marginStart=dp(12)})
            setOnClickListener {
                haptic(it)
                if(!expandedSettingsSections.add(title))expandedSettingsSections.remove(title)
                update(true)
            }
        })
        add(group,controls)
        update(false)
        add(body,card(group),bottom=12)
    }
    private fun buildWidgetSettings(body: LinearLayout) {
        val baseAllowed = { master() && bool(ModuleFeatures.DESKTOP) }
        val glassEnabled = { baseAllowed() && bool(SettingsProvider.KEY_PHOTO_WIDGET_BLUR) }
        val liquidSelected = { glassEnabled() && android.os.Build.VERSION.SDK_INT >= 33 && number(SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL) == WidgetSettings.MATERIAL_LIQUID }
        val christmasSelected = { glassEnabled() && android.os.Build.VERSION.SDK_INT >= 33 && number(SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL) == WidgetSettings.MATERIAL_CHRISTMAS }
        val customFrame = { glassEnabled() && number(SettingsProvider.KEY_PHOTO_WIDGET_STYLE) == 1 }

        fun addGeneral(target: LinearLayout) {
            val general = column()
            add(general, switchRow(
                getString(R.string.ui_widget_glass),
                SettingsProvider.KEY_PHOTO_WIDGET_BLUR,
                getString(R.string.ui_widget_glass_hint),
            ))
            divider(general)
            val scopeRow = labeledChoiceRow(
                R.string.ui_widget_scope,
                listOf(
                    WidgetSettings.PHOTO_ONLY to R.string.ui_widget_scope_photo,
                    WidgetSettings.ALL to R.string.ui_widget_scope_all,
                ),
                { number(WidgetSettings.SCOPE).coerceIn(0, 1) },
            ) { choice ->
                save(WidgetSettings.SCOPE, choice)
                refreshControls()
            }
            gate(scopeRow, glassEnabled)
            add(general, scopeRow)
            val opacityControls = column()
            divider(opacityControls)
            flatSlider(opacityControls, R.string.ui_widget_content_opacity, SettingsProvider.KEY_PHOTO_WIDGET_OPACITY)
            gate(opacityControls, glassEnabled)
            add(general, opacityControls)
            gate(general, baseAllowed)
            add(target, card(general), bottom = 12)
        }

        fun addStyle(target: LinearLayout) {
            val glassControls = column()
            val glassOptions = buildList {
                add(WidgetSettings.MATERIAL_FROSTED to R.string.ui_mode_frosted)
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    add(WidgetSettings.MATERIAL_LIQUID to R.string.ui_mode_liquid)
                    add(WidgetSettings.MATERIAL_CHRISTMAS to R.string.ui_mode_christmas)
                }
            }
            add(glassControls, labeledChoiceRow(
                R.string.ui_widget_glass_type,
                glassOptions,
                {
                    val raw = number(SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL)
                    if (android.os.Build.VERSION.SDK_INT >= 33 && raw in WidgetSettings.MATERIAL_FROSTED..WidgetSettings.MATERIAL_CHRISTMAS) raw
                    else WidgetSettings.MATERIAL_FROSTED
                },
            ) { material ->
                save(SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL, material)
                refreshControls()
            })
            flatSlider(glassControls, R.string.ui_blur_radius, WidgetSettings.RADIUS, maximum = 50, suffix = " dp")
            flatSlider(glassControls, R.string.ui_widget_blur_transparency, WidgetSettings.BLUR_TRANSPARENCY)
            gate(glassControls, glassEnabled)
            add(target, card(glassControls), bottom = 12)

            if (android.os.Build.VERSION.SDK_INT >= 33) {
                val opticsControls = column()
                flatSlider(opticsControls, R.string.ui_glass_dispersion, WidgetSettings.DISPERSION)
                flatSlider(opticsControls, R.string.ui_liquid_width, SettingsProvider.KEY_PHOTO_WIDGET_LIQUID_WIDTH)
                flatSlider(opticsControls, R.string.ui_liquid_distortion, SettingsProvider.KEY_PHOTO_WIDGET_LIQUID_DISTORTION, maximum = 300)
                gate(opticsControls, liquidSelected)
                addIconSettingsGroup(target, R.string.ui_widget_group_optics, opticsControls)

                val winter = column()
                addChristmasSettings(winter, christmasSelected, collapsible = false)
                fun syncWinter() {
                    winter.visibility = if (christmasSelected()) View.VISIBLE else View.GONE
                }
                syncWinter()
                refreshers.add(::syncWinter)
                add(target, winter)
            }

            val shapeControls = column()
            add(shapeControls, labeledChoiceRow(
                R.string.ui_widget_frame,
                listOf(
                    0 to R.string.ui_photo_original,
                    1 to R.string.ui_widget_custom_frame,
                ),
                { number(SettingsProvider.KEY_PHOTO_WIDGET_STYLE).coerceIn(0, 1) },
            ) { style ->
                save(SettingsProvider.KEY_PHOTO_WIDGET_STYLE, style)
                refreshControls()
            })
            val customCorner = column()
            divider(customCorner)
            flatSlider(customCorner, R.string.ui_glass_corner, SettingsProvider.KEY_PHOTO_WIDGET_CORNER, maximum = 50)
            flatSlider(customCorner, R.string.ui_glass_shade, SettingsProvider.KEY_PHOTO_WIDGET_SHADE)
            gate(customCorner, customFrame)
            add(shapeControls, customCorner)
            val rimRow = column()
            divider(rimRow)
            flatSlider(rimRow, R.string.ui_glass_rim, SettingsProvider.KEY_PHOTO_WIDGET_RIM)
            fun syncRim() {
                rimRow.visibility = if (christmasSelected()) View.GONE else View.VISIBLE
            }
            syncRim()
            refreshers.add(::syncRim)
            gate(rimRow) { glassEnabled() && !christmasSelected() }
            add(shapeControls, rimRow)
            gate(shapeControls, glassEnabled)
            addIconSettingsGroup(target, R.string.ui_widget_frame, shapeControls)

            val fadeControls = column()
            flatSlider(fadeControls, R.string.ui_glass_glow, SettingsProvider.KEY_PHOTO_WIDGET_GLOW)
            val fadeDetails = column()
            divider(fadeDetails)
            flatSlider(fadeDetails, R.string.ui_photo_fade_height, WidgetSettings.FADE_HEIGHT)
            flatSlider(fadeDetails, R.string.ui_photo_fade_smoothness, WidgetSettings.FADE_SMOOTHNESS)
            gate(fadeDetails) { glassEnabled() && number(SettingsProvider.KEY_PHOTO_WIDGET_GLOW) > 0 }
            add(fadeControls, fadeDetails)
            gate(fadeControls, glassEnabled)
            addIconSettingsGroup(target, R.string.ui_widget_group_fade, fadeControls)

            addEdgeControls(
                target,
                EdgeSettings.SURFACE_WIDGETS,
                { glassEnabled() && !christmasSelected() },
                visible = { !christmasSelected() },
            )
        }

        fun addColors(target: LinearLayout) {
            val backdropBrightness = column()
            flatSlider(backdropBrightness, R.string.ui_glass_backdrop_brightness, WidgetSettings.BACKDROP_BRIGHTNESS, maximum = 200)
            gate(backdropBrightness, glassEnabled)
            add(target, card(backdropBrightness), bottom = 12)

            val plateTint = column()
            val bgTintActive = { glassEnabled() && bool(WidgetSettings.BG_TINT_ENABLED) }
            add(plateTint, switchRow(getString(R.string.ui_background_color), WidgetSettings.BG_TINT_ENABLED))
            val bgWallpaper = switchRow(getString(R.string.ui_coloring_wallpaper), WidgetSettings.BG_TINT_WALLPAPER)
            gate(bgWallpaper, bgTintActive)
            divider(plateTint)
            add(plateTint, bgWallpaper)
            divider(plateTint)
            addColorBands(
                plateTint,
                listOf(WidgetSettings.BG_TINT_HUE, WidgetSettings.BG_TINT_SATURATION, WidgetSettings.BG_TINT_BRIGHTNESS),
                R.string.ui_brightness,
                bgTintActive,
            ) { bgTintActive() && !bool(WidgetSettings.BG_TINT_WALLPAPER) }
            val bgExtra = column()
            divider(bgExtra)
            flatSlider(bgExtra, R.string.ui_tint_lightness, WidgetSettings.BG_TINT_LIGHTNESS, maximum = 100, minimum = -100, signed = true)
            flatSlider(bgExtra, R.string.ui_plate_opacity, WidgetSettings.BG_TINT_OPACITY)
            gate(bgExtra, bgTintActive)
            add(plateTint, bgExtra)
            gate(plateTint, glassEnabled)
            addIconSettingsGroup(target, R.string.ui_widget_group_plate, plateTint)

            val contentTint = column()
            val contentTintActive = { glassEnabled() && bool(SettingsProvider.KEY_PHOTO_WIDGET_TINT) }
            add(contentTint, switchRow(
                getString(R.string.ui_widget_tint),
                SettingsProvider.KEY_PHOTO_WIDGET_TINT,
                getString(R.string.ui_widget_tint_hint),
            ))
            val contentWallpaper = switchRow(getString(R.string.ui_coloring_wallpaper), WidgetSettings.WALLPAPER_TINT)
            gate(contentWallpaper, contentTintActive)
            divider(contentTint)
            add(contentTint, contentWallpaper)
            divider(contentTint)
            addColorBands(
                contentTint,
                listOf(WidgetSettings.HUE, WidgetSettings.TINT_SATURATION, WidgetSettings.TINT_BRIGHTNESS),
                R.string.ui_brightness,
                contentTintActive,
            ) { contentTintActive() && !bool(WidgetSettings.WALLPAPER_TINT) }
            val contentExtra = column()
            divider(contentExtra)
            flatSlider(contentExtra, R.string.ui_tint_transparency, WidgetSettings.TINT_TRANSPARENCY)
            flatSlider(contentExtra, R.string.ui_tint_lightness, WidgetSettings.LIGHTNESS, maximum = 100, minimum = -100, signed = true)
            gate(contentExtra, contentTintActive)
            add(contentTint, contentExtra)
            gate(contentTint, glassEnabled)
            addIconSettingsGroup(target, R.string.ui_widget_group_content, contentTint)

            val elements = column()
            add(elements, switchRow(
                getString(R.string.ui_widget_elements_follow_background),
                WidgetSettings.ELEMENTS_FOLLOW_BG,
                getString(R.string.ui_widget_elements_follow_background_hint),
            ))
            val independent = { glassEnabled() && !bool(WidgetSettings.ELEMENTS_FOLLOW_BG) }
            val elementTintSwitch = switchRow(
                getString(R.string.ui_widget_text_colors),
                WidgetSettings.LOGO_TINT,
                getString(R.string.ui_widget_text_colors_hint),
            )
            gate(elementTintSwitch, independent)
            divider(elements)
            add(elements, elementTintSwitch)
            val elementTintActive = { independent() && bool(WidgetSettings.LOGO_TINT) }
            divider(elements)
            addColorBands(
                elements,
                listOf(WidgetSettings.LOGO_HUE, WidgetSettings.LOGO_SATURATION, WidgetSettings.LOGO_BRIGHTNESS),
                R.string.ui_brightness,
                elementTintActive,
                elementTintActive,
            )
            val elementTransparency = column()
            divider(elementTransparency)
            flatSlider(elementTransparency, R.string.ui_widget_elements_tint_transparency, WidgetSettings.LOGO_TRANSPARENCY)
            gate(elementTransparency, elementTintActive)
            add(elements, elementTransparency)
            gate(elements, glassEnabled)
            addIconSettingsGroup(target, R.string.ui_widget_group_elements, elements)
        }

        if (!useCoui) {
            addGeneral(body)
            addStyle(body)
            addColors(body)
            return
        }

        when (widgetTab) {
            WidgetTab.GENERAL -> addGeneral(body)
            WidgetTab.STYLE -> addStyle(body)
            WidgetTab.COLORS -> addColors(body)
        }
    }
    private fun buildBehaviorSettings(body:LinearLayout){
        if (useCoui) {
            buildCouiBehaviorSettings(body)
            return
        }
        add(body,text(getString(R.string.ui_blur_update),14f,true),bottom=24)
        val modes = column().apply { setPadding(dp(20),dp(20),dp(20),dp(12)) }
        val modeHeader = row()
        modeHeader.addView(text(getString(R.string.ui_blur_mode),18f,bold=true),LinearLayout.LayoutParams(0,-2,1f))
        modeHeader.addView(reset(SettingsProvider.KEY_BLUR_MODE))
        add(modes,modeHeader,bottom=12)
        val radioGroup = RadioGroup(this)
        val selected = number(SettingsProvider.KEY_BLUR_MODE)
        val modeIds=mutableMapOf<Int,Int>()
        for ((mode,label,description) in listOf(
            Triple(SettingsProvider.BLUR_MODE_LIVE,getString(R.string.ui_live_blur),getString(R.string.ui_live_blur_description)),
            Triple(SettingsProvider.BLUR_MODE_WALLPAPER,getString(R.string.ui_static_blur),getString(R.string.ui_static_blur_description)))) {
            val item = com.google.android.material.radiobutton.MaterialRadioButton(this).apply {
                id=View.generateViewId(); text=label; textSize=16f; minHeight=dp(48); tag=mode
                isChecked=selected==mode
            }
            radioGroup.addView(item)
            modeIds[mode]=item.id
            // Native radio grouping owns selection and accessibility state.
            val subtitle = text(description,12f,true).apply { setPadding(dp(40),0,0,dp(12)) }
            radioGroup.addView(subtitle)
        }
        radioGroup.setOnCheckedChangeListener { group,id ->
            val button=group.findViewById<View>(id)
            val mode=button?.tag as? Int
            if(mode != null && !updatingUi) { haptic(button); save(SettingsProvider.KEY_BLUR_MODE,mode) }
        }
        refreshers.add { modeIds[number(SettingsProvider.KEY_BLUR_MODE)]?.let { radioGroup.check(it) } }
        add(modes,radioGroup)
        val modeCard=card(modes);gate(modeCard,::blur);add(body,modeCard,bottom=12)
        val animationBlur = card(staticAnimationBlurRow())
        gate(animationBlur,::blur)
        add(body,animationBlur,bottom=12)
        val swipe=card(slider(getString(R.string.ui_swipe_blur_fps),SettingsProvider.KEY_SWIPE_FPS,1,120," FPS",
            getString(R.string.ui_swipe_blur_fps_hint)))
        gate(swipe){blur() && number(SettingsProvider.KEY_BLUR_MODE)==SettingsProvider.BLUR_MODE_LIVE}
        add(body,swipe,bottom=12)
        val liveFps=card(slider(getString(R.string.ui_live_blur_fps),SettingsProvider.KEY_LIVE_FPS,1,60," FPS"))
        gate(liveFps){blur() && number(SettingsProvider.KEY_BLUR_MODE)==SettingsProvider.BLUR_MODE_LIVE}
        add(body,liveFps,bottom=12)
        dockBlurUpdates(body)
        val lead=card(switchRow(getString(R.string.ui_swipe_blur_lead),SettingsProvider.KEY_SWIPE_LEAD,
            getString(R.string.ui_swipe_blur_lead_hint)))
        gate(lead){blur() && number(SettingsProvider.KEY_BLUR_MODE)==SettingsProvider.BLUR_MODE_LIVE}
        add(body,lead,bottom=12)
        val idle=card(switchRow(getString(R.string.ui_energy_saving),SettingsProvider.KEY_IDLE_PAUSE,
            getString(R.string.ui_energy_saving_description)))
        gate(idle) { blur() && number(SettingsProvider.KEY_BLUR_MODE)==SettingsProvider.BLUR_MODE_LIVE }
        add(body,idle,bottom=24)
    }

    private fun buildCouiBehaviorSettings(body: LinearLayout) {
        val options=listOf(SettingsProvider.BLUR_MODE_LIVE to getString(R.string.ui_live_blur),
            SettingsProvider.BLUR_MODE_WALLPAPER to getString(R.string.ui_static_blur))
        val description=text("",13f,muted=true).apply {setPaddingRelative(dp(16),0,dp(16),dp(16))}
        fun updateMode(){
            val live=number(SettingsProvider.KEY_BLUR_MODE)==SettingsProvider.BLUR_MODE_LIVE
            description.setText(if(live)R.string.ui_live_blur_description else R.string.ui_static_blur_description)
        }
        updateMode()
        refreshers.add(::updateMode)
        val modes=column()
        add(modes,kbeChoice(getString(R.string.ui_blur_mode),options,{number(SettingsProvider.KEY_BLUR_MODE)}) { mode ->
            if(mode!=number(SettingsProvider.KEY_BLUR_MODE)){
                settingsBody?.let {layoutTransition(it)}
                save(SettingsProvider.KEY_BLUR_MODE,mode)
                updateMode()
            }
        })
        add(modes, description)
        val modeCard = card(modes)
        gate(modeCard, ::blur)
        add(body, modeCard, bottom = 12)
        val animation = card(staticAnimationBlurRow())
        gate(animation, ::blur)
        add(body, animation, bottom = 16)

        groupHeading(body, R.string.ui_update_rate)
        val rates = column()
        add(rates, slider(getString(R.string.ui_swipe_blur_fps), SettingsProvider.KEY_SWIPE_FPS, 1, 120, " FPS",
            getString(R.string.ui_swipe_blur_fps_hint)))
        divider(rates)
        add(rates, slider(getString(R.string.ui_live_blur_fps), SettingsProvider.KEY_LIVE_FPS, 1, 60, " FPS"))
        val rateCard = card(rates, contentInset = 8)
        val live = { blur() && number(SettingsProvider.KEY_BLUR_MODE) == SettingsProvider.BLUR_MODE_LIVE }
        gate(rateCard, live)
        add(body, rateCard, bottom = 12)
        dockBlurUpdates(body)
        val behavior = column()
        add(behavior, switchRow(getString(R.string.ui_swipe_blur_lead), SettingsProvider.KEY_SWIPE_LEAD,
            getString(R.string.ui_swipe_blur_lead_hint)))
        divider(behavior)
        add(behavior, switchRow(getString(R.string.ui_energy_saving), SettingsProvider.KEY_IDLE_PAUSE,
            getString(R.string.ui_energy_saving_description)))
        val behaviorCard = card(behavior)
        gate(behaviorCard, live)
        add(body, behaviorCard)
    }
    private fun dockBlurUpdates(body: LinearLayout) {
        val controls = column()
        add(controls, switchRow(getString(R.string.ui_dock_live_blur), SettingsProvider.KEY_DOCK_LIVE_BLUR))
        divider(controls)
        val fps = slider(getString(R.string.ui_dock_blur_fps), SettingsProvider.KEY_DOCK_BLUR_FPS, 1, 60, " FPS")
        val enabled = { master() && bool(ModuleFeatures.DESKTOP) && bool(SettingsProvider.KEY_DOCK_ENABLED) }
        gate(fps) { enabled() && bool(SettingsProvider.KEY_DOCK_LIVE_BLUR) }
        add(controls, fps)
        val section = card(controls, contentInset = if (useCoui) 8 else 0)
        gate(section, enabled)
        add(body, section, bottom = 12)
    }
    private fun staticAnimationBlurRow(): LinearLayout {
        val subtitle = android.text.SpannableStringBuilder(getText(R.string.ui_static_animation_blur_hint))
        subtitle.append('\n').append(getText(R.string.ui_static_animation_blur_warning),
            android.text.style.ForegroundColorSpan(ContextCompat.getColor(this, R.color.coui_destructive)),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return switchRow(getString(R.string.ui_static_animation_blur), SettingsProvider.KEY_STATIC_ANIMATION_BLUR, subtitle)
    }

    private fun buildAnimationSettings(body:LinearLayout) {
        val enabled=SettingsProvider.KEY_APP_WINDOW_TILT
        val maintenance=column()
        add(maintenance,text(getString(R.string.ui_app_animation_support_ended),14f).apply {
            setTextColor(ContextCompat.getColor(context, R.color.coui_destructive))
            setPaddingRelative(dp(16),dp(12),dp(16),dp(6))
        })
        add(maintenance,couiValueRow(getString(R.string.ui_app_animation_pull_request)) {
            openCredit("https://github.com/immorgue/CherryPick-Icons/pulls")
        })
        add(body,card(maintenance),bottom=12)
        add(body,card(switchRow(getString(R.string.ui_app_window_tilt),enabled,
            getString(R.string.ui_app_animation_hint))),bottom=12)
        val effects=column()
        add(effects,switchRow(getString(R.string.ui_app_genie),SettingsProvider.KEY_APP_GENIE))
        val genieStrength=column()
        if(useCoui)flatSlider(genieStrength,R.string.ui_app_genie_strength,SettingsProvider.KEY_APP_GENIE_STRENGTH,maximum=200)
        else add(genieStrength,slider(getString(R.string.ui_app_genie_strength),SettingsProvider.KEY_APP_GENIE_STRENGTH,0,200,"%"))
        gate(genieStrength){master() && bool(enabled) && bool(SettingsProvider.KEY_APP_GENIE)}
        add(effects,genieStrength)
        divider(effects)
        add(effects,switchRow(getString(R.string.ui_app_droplet),SettingsProvider.KEY_APP_DROPLET))
        if (useCoui) divider(effects)
        add(effects,switchRow(getString(R.string.ui_app_gesture_bounce),SettingsProvider.KEY_APP_GESTURE_BOUNCE))
        val timing=column()
        for((label,key,unit) in listOf(
            Triple(R.string.ui_app_open_response,SettingsProvider.KEY_APP_OPEN_RESPONSE," ms"),
            Triple(R.string.ui_app_close_speed,SettingsProvider.KEY_APP_CLOSE_SPEED,"%"),
            Triple(R.string.ui_app_animation_slowdown,SettingsProvider.KEY_APP_ANIMATION_SLOWDOWN,"%")
        )){
            val range=SettingsProvider.APP_ANIMATION_RANGES.getValue(key)
            if(useCoui)flatSlider(timing,label,key,minimum=range.first,maximum=range.last,suffix=unit)
            else add(timing,slider(getString(label),key,range.first,range.last,unit))
        }
        add(timing,text(getString(R.string.ui_app_animation_timing_hint),12f,true)
            .apply { setPadding(dp(20),0,dp(20),dp(16)) })
        gate(effects){master() && bool(enabled)}
        gate(timing){master() && bool(enabled)}
        if(useCoui){
            addSettingsDisclosure(body,R.string.ui_app_animation_effects,effects)
            addSettingsDisclosure(body,R.string.ui_app_animation_timing,timing)
        }else{
            add(body,card(effects),bottom=12)
            add(body,card(timing),bottom=12)
        }
        add(body,actionButton().apply {
            text=getString(R.string.ui_reset_defaults)
            isAllCaps=false
            setOnClickListener {haptic(it);confirmReset(enabled)}
        },bottom=24)
    }

    private fun openCredit(url:String){
        try { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) }
        catch(_:ActivityNotFoundException){presetToast(R.string.ui_link_error)}
    }

    private fun desktopPositionEditor(body:LinearLayout) {
        val names=linkedMapOf(
            DesktopSizing.GRID_Y to getString(R.string.ui_desktop_grid_y),
            DesktopSizing.INDICATOR_Y to getString(R.string.ui_desktop_indicator_y),
            DesktopSizing.DOCK_Y to getString(R.string.ui_desktop_dock_y))
        add(body,text(getString(R.string.ui_desktop_positions_hint),14f,true),bottom=12)
        val content=column().apply {setPadding(dp(16),dp(16),dp(16),dp(16))}
        val preview=DesktopPositionPreview(this)
        content.addView(preview,LinearLayout.LayoutParams(-1,dp(260)))
        val choices=column()
        val buttons=linkedMapOf<String,MaterialButton>()
        val controls=column().apply {visibility=View.GONE}
        val label=text("",16f,bold=true).apply {accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
        add(controls,label,top=12,bottom=4)
        val value=text("",14f,true)
        add(controls,value)
        val slider=CouiSlider(this).apply {
            valueFrom=-120f;valueTo=120f;stepSize=1f;startFromMiddle=true
        }
        add(controls,slider)
        add(controls,text(getString(R.string.ui_desktop_position_hint),12f,true),bottom=8)
        var selected:String?=null
        fun formatted(n:Int)="${if(n>0)"+" else ""}$n dp"
        fun updatePreview(){
            preview.positions=names.keys.associateWith {number(it)}
            preview.cellWidthPercent=number(DesktopSizing.CELL_WIDTH)
            preview.cellHeightPercent=number(DesktopSizing.CELL_HEIGHT)
        }
        updatePreview()
        val cellControls=column()
        add(cellControls,text(getString(R.string.ui_desktop_grid_cells),18f,bold=true),top=20,bottom=8)
        add(cellControls,text(getString(R.string.ui_desktop_grid_cells_hint),14f,true),bottom=8)
        for((title,key) in listOf(R.string.ui_desktop_cell_width to DesktopSizing.CELL_WIDTH,
            R.string.ui_desktop_cell_height to DesktopSizing.CELL_HEIGHT))
            add(cellControls,slider(getString(title),key,80,120,"%",onPreview={updatePreview()}))
        add(controls,cellControls)
        refreshers.add {updatePreview()}
        fun select(key:String,animate:Boolean=true){
            slider.commitValue()
            selected=key;preview.selected=key
            cellControls.visibility=if(key==DesktopSizing.GRID_Y)View.VISIBLE else View.GONE
            slider.value=number(key).coerceIn(-120,120).toFloat()
            label.text=names[key];value.text=formatted(number(key));slider.contentDescription=names[key]
            buttons.forEach {(id,button)->button.isChecked=id==key}
            if(animate)reveal(controls,true)else controls.visibility=View.VISIBLE
        }
        preview.onSelect={key -> haptic(preview);select(key)}
        for((key,name) in names){
            val button=actionButton().apply {
                text=name;isAllCaps=false;minHeight=dp(48);isCheckable=true
                setOnClickListener {haptic(it);select(key)}
            }
            buttons[key]=button;add(choices,button,bottom=if (useCoui) 8 else 4)
        }
        slider.onValueChanged = { position ->
            val key=selected
            if(key!=null){
                val n=position.roundToInt();prefs.edit().putInt(key,n).apply();value.text=formatted(n);updatePreview()
            }
        }
        slider.onFinish = { position -> selected?.let { save(it, position.roundToInt()) } }
        add(controls,actionButton().apply {
            text=getString(R.string.ui_reset_defaults);isAllCaps=false;minHeight=dp(48)
            setOnClickListener {
                val key=selected ?: return@setOnClickListener
                haptic(it)
                val keys=if(key==DesktopSizing.GRID_Y)listOf(key,DesktopSizing.CELL_WIDTH,DesktopSizing.CELL_HEIGHT)else listOf(key)
                resetToDefaults(keys)
                select(key,animate=false)
            }
        })
        // The position slider sits immediately below the diagram; the named
        // buttons remain available for screen readers and overlapping elements.
        add(content,controls)
        add(content,choices,top=12)
        add(body,card(content))
        select(DesktopSizing.GRID_Y,animate=false)
    }

    private fun logoOverrides() = IconLogoOverrides.read(prefs.getStringSet(IconLogoOverrides.KEY,emptySet()).orEmpty())

    private fun saveLogoOverrides(values: Map<String,IconLogoOverrides.Placement>) {
        val key=IconLogoOverrides.KEY
        val entries=IconLogoOverrides.encode(values)
        if(prefs.getStringSet(key,emptySet())==entries)return
        prefs.edit().apply { if(entries.isEmpty())remove(key) else putStringSet(key,entries) }.apply()
        contentResolver.notifyChange(SettingsProvider.CONTENT_URI,null)
    }

    private fun addAppIconList(shell: LinearLayout) {
        val state = appIconList
        state.configured = logoOverrides().keys
        shell.addView(androidx.compose.ui.platform.ComposeView(this).apply {
            setContent {
                CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides composeBackOwner) {
                    AppIconList(state, useCoui, communityIconPreset.isEmpty(), onBack = { goBack() },
                        onOpen = { app ->
                            scrollOffsets.remove(SettingsScreen.APP_ICON_EDITOR)
                            editedApp = app.packageName to app.label
                            navigate(SettingsScreen.APP_ICON_EDITOR)
                        }, onReset = { selected ->
                            val remaining = logoOverrides() - selected
                            saveLogoOverrides(remaining)
                            state.configured = remaining.keys
                        }, onApplyPreset = {
                            saveLogoOverrides(communityIconPreset)
                            state.configured = communityIconPreset.keys
                            Toast.makeText(this@MainActivity, R.string.ui_app_icons_preset_applied, Toast.LENGTH_SHORT).show()
                        })
                }
            }
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        if (state.apps != null) return
        executor.execute {
            val apps = runCatching {
                val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val sort = java.text.Collator.getInstance(resources.configuration.locales[0])
                packageManager.queryIntentActivities(launcher, 0).distinctBy { it.activityInfo.packageName }.map { info ->
                    val name = info.activityInfo.packageName
                    val label = runCatching { info.loadLabel(packageManager).toString() }.getOrDefault(name)
                    LauncherApp(name, label, runCatching { info.loadIcon(packageManager) }.getOrNull())
                }.sortedWith { first, second ->
                    sort.compare(first.label, second.label).takeIf { it != 0 } ?: first.packageName.compareTo(second.packageName)
                }
            }
            runOnUiThread {
                if (!isDestroyed) {
                    state.failed = apps.isFailure
                    state.apps = apps.getOrNull()
                    val names = state.apps.orEmpty().mapTo(mutableSetOf()) { it.packageName }
                    state.selected = state.selected.intersect(names)
                }
            }
        }
    }

    private fun buildAppIconEditor(body: LinearLayout) {
        val (name)=editedApp ?: return
        val preview=appearancePreview ?: return
        com.cosmod.launcherglass.util.LauncherIconPreview.request(preview, name) { sample ->
            if (!isDestroyed && appearancePreview === preview) preview.setLauncherIcon(sample)
        }
        val logo=IconLogoOverrides
        var placement=logoOverrides()[name] ?: logo.default
        preview.setLogoPlacement(placement)
        val controls=column()
        val sliders=mutableListOf<Pair<CouiSlider,TextView>>()
        fun save(){saveLogoOverrides(logoOverrides()+(name to placement))}
        for ((index,label) in listOf(R.string.ui_app_icon_logo_zoom,R.string.ui_app_icon_logo_x,R.string.ui_app_icon_logo_y).withIndex()) {
            if(index>0)divider(controls)
            fun formatted(value:Int)="${if(index>0 && value>0) "+" else ""}$value%"
            val range=if(index==0)logo.zoom else logo.offset
            val initial=when(index){0->placement.zoom;1->placement.x;else->placement.y}
            val group=column().apply {setPaddingRelative(dp(16),dp(10),dp(16),dp(6))}
            val labels=row()
            labels.addView(text(getString(label),16f),LinearLayout.LayoutParams(0,-2,1f))
            val value=text(formatted(initial),14f,true)
            labels.addView(value)
            add(group,labels)
            fun update(next:Int){
                placement=when(index){
                    0 -> placement.copy(zoom=next)
                    1 -> placement.copy(x=next)
                    else -> placement.copy(y=next)
                }
                value.text=formatted(next)
                preview.setLogoPlacement(placement)
            }
            val slider=CouiSlider(this).apply {
                valueFrom=range.first.toFloat()
                valueTo=range.last.toFloat()
                stepSize=1f
                startFromMiddle=index!=0
                this.value=initial.toFloat()
                contentDescription=getString(label)
                onValueChanged={update(it.roundToInt())}
                onFinish={update(it.roundToInt());save()}
            }
            sliders.add(slider to value)
            add(group,slider)
            add(controls,group)
        }
        add(body,card(controls),bottom=12)
        fun resetPlacement() {
            sliders.forEach { (slider, _) -> slider.commitValue() }
            placement = logo.default
            save()
            sliders.forEachIndexed { index, (slider, value) ->
                val n = if (index == 0) logo.default.zoom else 0
                slider.value = n.toFloat()
                value.text = "$n%"
            }
            preview.setLogoPlacement(placement)
        }
        add(body, object : CouiComposeControl(this, 48) {
            init {
                content {
                    io.github.suqi8.coui.kmp.basic.TextButton(text = getString(R.string.ui_reset_defaults),
                        onClick = ::resetPlacement, modifier = androidx.compose.ui.Modifier.fillMaxWidth())
                }
            }
        })
        executor.execute {
            val sample=runCatching {AppearanceIcons.forApp(this,name)}.getOrNull()
            runOnUiThread {
                if(!isDestroyed && appearancePreview===preview){
                    if(sample!=null)preview.setAppIcon(sample)
                    else add(body,text(getString(R.string.ui_app_icon_preview_unavailable),13f,true),top=12)
                }
            }
        }
    }

    private val desktopSizeControls=listOf(
        Triple(R.string.ui_desktop_icon_size,DesktopSizing.ICON_SCALE,R.string.ui_desktop_icon_size_hint),
        Triple(R.string.ui_desktop_widget_gaps,DesktopSizing.WIDGET_GAPS,R.string.ui_desktop_widget_gaps_hint),
        Triple(R.string.ui_desktop_bottom_bias,DesktopSizing.BOTTOM_BIAS,R.string.ui_desktop_bottom_bias_hint))

    private fun desktopDesignerSection(body:LinearLayout) {
        if(useCoui){
            buildCouiDesktopDesigner(body)
            return
        }
        desktopPositionEditor(body)
        val content=column().apply {setPadding(dp(16),dp(16),dp(16),dp(8))}
        add(content,text(getString(R.string.ui_desktop_sizing),18f,bold=true),bottom=8)
        val sizing=column()
        for((label,key,hint) in desktopSizeControls) {
            val range=DesktopSizing.ranges.getValue(key)
            add(sizing,slider(getString(label),key,range.first,range.last,"%",getString(hint)))
        }
        add(sizing,text(getString(R.string.ui_desktop_sizing_restart),13f,true),top=8,bottom=12)
        add(sizing,actionButton().apply {
            text=getString(R.string.ui_reset_defaults);isAllCaps=false;minHeight=dp(48)
            setOnClickListener {haptic(it);resetToDefaults(desktopSizeControls.map {size -> size.second})}
        },bottom=12)
        add(content,sizing)
        add(body,card(content),top=24)
    }

    private fun buildCouiDesktopDesigner(body:LinearLayout){
        add(body,card(switchRow(getString(R.string.ui_desktop_title),ModuleFeatures.LAYOUT)),bottom=12)

        val elements=listOf(
            DesktopSizing.GRID_Y to R.string.ui_desktop_grid_y,
            DesktopSizing.INDICATOR_Y to R.string.ui_desktop_indicator_y,
            DesktopSizing.DOCK_Y to R.string.ui_desktop_dock_y)
        val keys=elements.map {it.first}
        val preview=DesktopPositionPreview(this, coui=true)
        fun syncPreview(){
            preview.positions=keys.associateWith(::number)
            preview.cellWidthPercent=number(DesktopSizing.CELL_WIDTH)
            preview.cellHeightPercent=number(DesktopSizing.CELL_HEIGHT)
        }
        syncPreview()
        refreshers.add(::syncPreview)
        val positions=column()
        positions.addView(preview,LinearLayout.LayoutParams(-1,dp(182)))
        val sliders=elements.map { (key,label) ->
            desktopAdjustment(label,key," dp") { n -> preview.positions=preview.positions+(key to n) }
        }
        fun select(index:Int){
            if(preview.selected!=null && preview.selected!=keys[index])layoutTransition(positions,210)
            preview.selected=keys[index]
            sliders.forEachIndexed {i,view -> view.visibility=if(i==index)View.VISIBLE else View.GONE}
        }
        var selectedTab by mutableStateOf(0)
        val tabs=kbePreference(this){ enabled ->
            KbeTheme(interfaceGlass) {
                SegmentButton(items=listOf(getString(R.string.ui_desktop_grid_choice),
                    getString(R.string.ui_desktop_pages_choice),getString(R.string.ui_desktop_dock_y)),
                    selectedIndex=selectedTab,
                    onSelectedIndexChange={index ->
                        if(enabled){selectedTab=index;select(index)}
                    },modifier=Modifier.fillMaxWidth(),materialEffect=interfaceGlass,dragAnimationEnabled=interfaceGlass)
            }
        }
        positions.addView(tabs,LinearLayout.LayoutParams(-1,-2).apply {marginStart=dp(16);marginEnd=dp(16)})
        sliders.forEach { add(positions,it,top=4) }
        add(positions,text(getString(R.string.ui_desktop_offset_hint),12f,muted=true).apply {
            setPaddingRelative(dp(16),0,dp(16),dp(12))
        })
        preview.onSelect={key ->
            val index=keys.indexOf(key)
            if(index>=0){haptic(preview);selectedTab=index;select(index)}
        }
        select(0)
        addSettingsDisclosure(body,R.string.ui_desktop_positions,positions)

        val cells=column()
        add(cells,desktopAdjustment(R.string.ui_desktop_cell_width,DesktopSizing.CELL_WIDTH,"%") {
            preview.cellWidthPercent=it
        })
        divider(cells)
        add(cells,desktopAdjustment(R.string.ui_desktop_cell_height,DesktopSizing.CELL_HEIGHT,"%") {
            preview.cellHeightPercent=it
        })
        addSettingsDisclosure(body,R.string.ui_desktop_grid_cells,cells)

        val sizes=column()
        for((label,key,hint) in desktopSizeControls){
            if(sizes.childCount>0)divider(sizes)
            add(sizes,desktopAdjustment(label,key,"%",hint=hint))
        }
        add(sizes,text(getString(R.string.ui_desktop_sizing_restart),12f,muted=true).apply {
            setPaddingRelative(dp(16),dp(6),dp(16),0)
        })
        add(sizes,text(getString(R.string.ui_reset_defaults),14f).apply {
            setPaddingRelative(dp(16),0,dp(16),0)
            minimumHeight=dp(44)
            gravity=Gravity.CENTER_VERTICAL
            setTextColor(primary)
            isFocusable=true
            rowRipple(this)
            setOnClickListener {haptic(it);resetToDefaults(desktopSizeControls.map {size -> size.second})}
        })
        addSettingsDisclosure(body,R.string.ui_desktop_sizing,sizes)
    }

    private fun desktopAdjustment(label:Int,key:String,unit:String,hint:Int?=null,onPreview:((Int)->Unit)?=null):View {
        val range=DesktopSizing.ranges.getValue(key)
        val binding=FlatSliderBinding(
            read={number(key)},default=SettingsDefaults.integer(key),
            commit={value -> save(key,value);refreshControls()},
            format={value -> "${if(range.first<0 && value>0)"+" else ""}$value$unit"})
        return slider(getString(label),key,range.first,range.last,unit,hint?.let(::getString),
            onPreview=onPreview,flat=binding,centered=range.first<0)
    }

    private fun saveAppearancePreset(name:String){
        if(savingAppearance)return
        savingAppearance=true
        val snapshot=prefs.all
        val wallpaper=previewWallpaper.takeIf {previewWallpaperLoaded && !previewWallpaperLoading}
        val icons=previewGlyphs
        val width=320
        val display=resources.displayMetrics
        val height=(width*display.heightPixels.toFloat()/display.widthPixels).roundToInt().coerceIn(540,850)
        executor.execute {
            val image=wallpaper ?: runCatching { PreviewWallpaper.read(this) }.getOrNull()
            val samples=icons.ifEmpty {runCatching {AppearanceIcons.system(this)}.getOrDefault(emptyList())}
            runOnUiThread {
                if(isDestroyed)return@runOnUiThread
                val preview=ModuleAppearancePreview(this,prefs,executor,"preset_desktop",frozenSettings=snapshot)
                preview.setCornerRadius(0f)
                preview.setSource(image,samples.ifEmpty {listOf(appPreviewIcon)})
                runCatching {
                    preview.capturePreset(width,height) { bitmap ->
                        if(isDestroyed){bitmap.recycle();return@capturePreset}
                        runPresetOperation(onComplete={savingAppearance=false}) {
                            try { appearancePresets.save(name,SettingsTransfer.export(snapshot),bitmap) }
                            finally { bitmap.recycle() }
                            runOnUiThread { if(!isDestroyed)refreshAppearancePresets() }
                            presetToast(R.string.ui_preset_saved)
                        }
                    }
                }.onFailure {
                    savingAppearance=false
                    showPresetError(it)
                }
            }
        }
    }

    private fun confirmAppearancePreset(preset:AppearancePresets.Entry){
        MaterialAlertDialogBuilder(this).setTitle(preset.name)
            .setMessage(R.string.ui_apply_preset_confirmation)
            .setNegativeButton(R.string.ui_cancel,null)
            .setPositiveButton(R.string.ui_apply_preset){_,_ ->
                runPresetOperation {
                    SettingsTransfer.apply(prefs,appearancePresets.settings(preset.id))
                    WallpaperProfiles.saveCurrent(this,prefs)
                    contentResolver.notifyChange(SettingsProvider.CONTENT_URI,null)
                    runOnUiThread { if(!isDestroyed)refreshControls() }
                    presetToast(R.string.ui_preset_applied)
                }
            }.show()
    }

    private fun choosePreset(){
        val request=Intent(Intent.ACTION_GET_CONTENT).apply {
            type="*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("application/zip","application/x-zip-compressed","application/json","text/plain","application/octet-stream"))
        }
        try {importSettings.launch(request)}
        catch(_:ActivityNotFoundException){presetToast(R.string.ui_file_picker_error)}
    }

    private fun importPreset(uri:Uri)=runPresetOperation {
        val name=runCatching {
            contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                if(it.moveToFirst())it.getString(0).substringBeforeLast('.')else null
            }
        }.getOrNull()?.takeIf {it.isNotBlank()} ?: formatPresetDate(System.currentTimeMillis())
        requireNotNull(contentResolver.openInputStream(uri)).use {appearancePresets.import(it,name)}
        runOnUiThread {
            if(!isDestroyed){
                if(appearanceList==null)navigate(SettingsScreen.PERSONALIZATION)else refreshAppearancePresets()
            }
        }
        presetToast(R.string.ui_settings_imported)
    }

    private fun runPresetOperation(onComplete:()->Unit={},operation:()->Unit){
        executor.execute {
            runCatching(operation).onFailure {error ->
                runOnUiThread { if(!isDestroyed)showPresetError(error) }
            }
            runOnUiThread { if(!isDestroyed)onComplete() }
        }
    }

    private fun showPresetError(error:Throwable){
        GlassLogger.e("Presets","Preset operation failed",error)
        Toast.makeText(this,getString(R.string.ui_settings_transfer_error,error.message.orEmpty()),Toast.LENGTH_LONG).show()
    }

    private fun presetToast(message:Int){
        runOnUiThread { if(!isDestroyed)Toast.makeText(this,message,Toast.LENGTH_SHORT).show() }
    }

    private fun folderSection(body:LinearLayout){
        val automatic=number(AutoIconStyle.ENGINE)==1
        val enabled=SettingsProvider.KEY_FOLDER_BLUR_ENABLED
        fun allowed()=if(automatic)master() else blur()
        fun folderEnabled()=allowed() && bool(enabled)
        fun folderOwnAllowed()=folderEnabled() && bool(FolderSettingsKeys.OWN)
        fun controls(content:LinearLayout){
            ownGlassControls(content,FolderSettingsKeys,getString(R.string.ui_folder_mode_hint),true,
                ::folderOwnAllowed,automaticFolder=automatic)
            addEdgeControls(content,EdgeSettings.SURFACE_FOLDERS,::folderEnabled)
        }
        if(useCoui){
            val transparentKey = SettingsProvider.KEY_CUSTOM_FOLDER_TRANSPARENT
            val options = listOf(
                R.string.ui_auto_folder_clear to R.string.ui_custom_folder_transparent_hint,
                (if (automatic) R.string.ui_auto_folder_tinted else R.string.ui_style_inherit) to
                    (if (automatic) R.string.ui_auto_folder_tinted_hint else R.string.ui_style_inherit_hint),
                R.string.ui_style_separate to R.string.ui_folder_separate_hint
            )
            fun current(): Int = when {
                automatic -> FolderSettingsKeys.automaticMode(bool(FolderSettingsKeys.OWN), bool(SettingsProvider.KEY_AUTO_FOLDER_TINT))
                bool(transparentKey) -> 0
                bool(FolderSettingsKeys.OWN) -> 2
                else -> 1
            }
            fun choose(mode: Int) {
                if (mode == current()) return
                if (automatic) save(FolderSettingsKeys.OWN, mode == FolderSettingsKeys.CUSTOM) {
                    if (mode != FolderSettingsKeys.CUSTOM)
                        putBoolean(SettingsProvider.KEY_AUTO_FOLDER_TINT, mode == FolderSettingsKeys.MATCH_ICONS)
                } else if (mode == 0) {
                    save(transparentKey, true)
                } else {
                    save(FolderSettingsKeys.OWN, mode == 2) { putBoolean(transparentKey, false) }
                }
                folderCustomTabs = (mode == 2)
                if (mode != 2) folderTab = FolderTab.DESIGN
                refreshControls()
            }

            if (folderTab == FolderTab.DESIGN || !folderCustomTabs) {
                val toggle = switchRow(getString(R.string.ui_folders), enabled)
                gate(toggle, ::allowed)
                add(body, card(toggle), bottom = 12)

                val details = column()
                val panel = column()
                val entry = labeledChoiceRow(R.string.ui_folder_appearance,
                    options.mapIndexed { index, option -> index to option.first }, ::current, ::choose)
                add(panel, entry)
                val description = text("", 13f, muted = true).apply { setPaddingRelative(dp(16), 0, dp(16), dp(16)) }
                fun updateDesc() { description.setText(options[current()].second) }
                updateDesc()
                refreshers.add(::updateDesc)
                add(panel, description)
                gate(panel, ::master)
                add(details, card(panel), bottom = 12)

                val customDesign = column()
                fun syncCustomDesign() {
                    val custom = current() == 2
                    folderCustomTabs = folderEnabled() && custom
                    customDesign.visibility = if (custom) View.VISIBLE else View.GONE
                }
                syncCustomDesign()
                refreshers.add(::syncCustomDesign)
                gate(customDesign, ::folderOwnAllowed)
                styleCards(customDesign, FolderSettingsKeys.key(SettingsProvider.KEY_BLUR_STYLE), true, ::folderOwnAllowed)

                val winter = column()
                if (android.os.Build.VERSION.SDK_INT >= 33) addChristmasSettings(winter, ::folderOwnAllowed, collapsible = false)
                val toneHolder = column()
                val toneGroup = column()
                val toneKey = FolderSettingsKeys.key(SettingsProvider.KEY_BLUR_TONE_ENABLED)
                for ((label, key) in listOf(
                    R.string.ui_plate_opacity to SettingsProvider.KEY_BG_OPACITY,
                    R.string.ui_blur_saturation to SettingsProvider.KEY_BLUR_SATURATION,
                    R.string.ui_blur_vibrancy to SettingsProvider.KEY_BLUR_VIBRANCY,
                    R.string.ui_blur_brightness to SettingsProvider.KEY_BLUR_LIGHTENING
                )) {
                    val max = if (key == SettingsProvider.KEY_BLUR_SATURATION || key == SettingsProvider.KEY_BLUR_VIBRANCY) 200 else 100
                    val neutral = when (key) {
                        SettingsProvider.KEY_BLUR_SATURATION, SettingsProvider.KEY_BLUR_VIBRANCY -> 100
                        SettingsProvider.KEY_BLUR_LIGHTENING -> 50
                        else -> 0
                    }
                    val hintRes = if (key == SettingsProvider.KEY_BLUR_SATURATION) R.string.ui_blur_saturation_hint else null
                    flatSlider(toneGroup, label, FolderSettingsKeys.key(key), maximum = max, neutral = neutral,
                        hint = hintRes, parentKey = toneKey)
                }
                gate(toneGroup, ::folderOwnAllowed)
                addIconSettingsGroup(toneHolder, R.string.ui_blur_tone, toneGroup)

                fun syncMaterial() {
                    val isWinter = android.os.Build.VERSION.SDK_INT >= 33 &&
                        number(FolderSettingsKeys.key(SettingsProvider.KEY_BLUR_STYLE)) == SettingsProvider.BLUR_STYLE_CHRISTMAS
                    winter.visibility = if (isWinter) View.VISIBLE else View.GONE
                    toneHolder.visibility = if (isWinter) View.GONE else View.VISIBLE
                }
                syncMaterial()
                refreshers.add(::syncMaterial)
                add(customDesign, winter)
                add(customDesign, toneHolder)
                add(details, customDesign)
                addEdgeControls(details, EdgeSettings.SURFACE_FOLDERS, ::folderEnabled)

                gate(details, ::folderEnabled)
                add(body, details)
            } else {
                val blurCard = column()
                val blurGroup = column()
                val radiusKey = FolderSettingsKeys.key(SettingsProvider.KEY_BLUR_RADIUS_ENABLED)
                flatSlider(blurGroup, R.string.ui_blur_radius, FolderSettingsKeys.key(SettingsProvider.KEY_BLUR_RADIUS),
                    maximum = 50, suffix = "", parentKey = radiusKey)
                if (bool(SettingsProvider.KEY_DEVELOPER_MODE)) {
                    flatSlider(blurGroup, R.string.ui_blur_quality, FolderSettingsKeys.key(SettingsProvider.KEY_BLUR_QUALITY),
                        hint = R.string.ui_blur_quality_hint, parentKey = radiusKey)
                }
                gate(blurGroup, ::folderOwnAllowed)
                addIconSettingsGroup(blurCard, R.string.ui_background_blur, blurGroup)
                gate(blurCard, ::folderOwnAllowed)
                add(body, blurCard)
                lensControls(body, FolderSettingsKeys::key, ::folderOwnAllowed)
            }
            return
        }
        section(body,getString(R.string.ui_folders),"",enabled,folderExpanded,
            {folderExpanded=it},::allowed,::folderEnabled,::controls)
    }

    private fun dockSection(body:LinearLayout){
        if(useCoui){
            val enabled=SettingsProvider.KEY_DOCK_ENABLED
            val toggle=switchRow(getString(R.string.ui_dock),enabled)
            gate(toggle,::master)
            add(body,card(toggle),bottom=12)
            val appearance=column()
            ownGlassControls(appearance,DockSettingsKeys,null,false,::dockOwn)
            gate(appearance){master() && bool(enabled)}
            add(body,appearance)
            val size=column()
            add(size,switchRow(getString(R.string.ui_dock_auto_length),SettingsProvider.KEY_DOCK_AUTO_LENGTH))
            flatSlider(size,R.string.ui_dock_side_padding,SettingsProvider.KEY_DOCK_SIDE_PADDING,maximum=SettingsProvider.DOCK_PADDING_MAX)
            flatSlider(size,R.string.ui_dock_vertical_padding,SettingsProvider.KEY_DOCK_VERTICAL_PADDING,maximum=SettingsProvider.DOCK_PADDING_MAX)
            flatSlider(size,R.string.ui_dock_radius,SettingsProvider.KEY_DOCK_RADIUS,hint=R.string.ui_dock_radius_hint)
            gate(size){master() && bool(enabled)}
            addSettingsDisclosure(body,R.string.ui_dock_size,size)
            addEdgeControls(body, EdgeSettings.SURFACE_DOCK, allowed = { master() && bool(enabled) })
            return
        }
        section(body,getString(R.string.ui_dock),"",SettingsProvider.KEY_DOCK_ENABLED,dockExpanded,
            {dockExpanded=it},::master,{master() && bool(SettingsProvider.KEY_DOCK_ENABLED)}) {content ->
            add(content,switchRow(getString(R.string.ui_dock_auto_length),SettingsProvider.KEY_DOCK_AUTO_LENGTH))
            collapsibleGroup(content,getString(R.string.ui_dock_size),SettingsProvider.KEY_DOCK_SIDE_PADDING) {details ->
                add(details,slider(getString(R.string.ui_dock_side_padding),SettingsProvider.KEY_DOCK_SIDE_PADDING,0,SettingsProvider.DOCK_PADDING_MAX,"%"))
                divider(details)
                add(details,slider(getString(R.string.ui_dock_vertical_padding),SettingsProvider.KEY_DOCK_VERTICAL_PADDING,0,SettingsProvider.DOCK_PADDING_MAX,"%"))
                divider(details)
                add(details,slider(getString(R.string.ui_dock_radius),SettingsProvider.KEY_DOCK_RADIUS,0,100,"%",getString(R.string.ui_dock_radius_hint)))
            }
            ownGlassControls(content,DockSettingsKeys,null,false,::dockOwn,top=8)
            addEdgeControls(content, EdgeSettings.SURFACE_DOCK, allowed = { master() && bool(SettingsProvider.KEY_DOCK_ENABLED) })
        }
    }

    /** Inner card with a title and a chevron: a collapsible group without a switch of its own. */
    private fun collapsibleGroup(parent:LinearLayout,label:String,resetKey:String,expanded:Boolean=false,content:(LinearLayout)->Unit) {
        val group=column()
        val details=column().apply {visibility=if(expanded)View.VISIBLE else View.GONE}
        divider(details)
        content(details)
        val line=row().apply {
            if(useCoui){setPadding(dp(16),dp(8),dp(8),dp(8));minimumHeight=dp(56)}
            else {setPadding(dp(16),dp(12),dp(8),dp(12));minimumHeight=dp(72)}
        }
        val labels=column()
        add(labels,text(label,16f))
        line.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        val chevron=expandButton(expanded,label) {open -> reveal(details,open)}
        line.addView(actions(listOf(chevron)))
        line.setOnLongClickListener {confirmReset(resetKey);true}
        if(useCoui)rowRipple(line)
        labels.isClickable=true;labels.isFocusable=true;labels.contentDescription=label
        labels.setOnClickListener {chevron.performClick()}
        if(useCoui)line.setOnClickListener {chevron.performClick()}
        add(group,line);add(group,details)
        add(parent,card(group,true),top=8,bottom=4)
    }

    /**
     * "Own settings" of a folder/dock scope. Off: the surface inherits the icon
     * glass. On: its own style, blur and tone groups, laid out like the icon ones.
     */
    private fun ownGlassControls(content:LinearLayout,scope:ScopedSettingsKeys,hint:String?,status:Boolean,
        allowed:()->Boolean,top:Int=0,automaticFolder:Boolean=false) {
        val isDock=scope===DockSettingsKeys
        val title=if(isDock)R.string.ui_dock_appearance else R.string.ui_folder_appearance
        val transparentKey = SettingsProvider.KEY_CUSTOM_FOLDER_TRANSPARENT
        val options=listOf(
            (if(isDock)R.string.ui_auto_icons_auto else R.string.ui_auto_folder_clear) to
                (if(isDock)R.string.ui_dock_auto_appearance_hint else R.string.ui_custom_folder_transparent_hint),
            if(automaticFolder)R.string.ui_auto_folder_tinted to R.string.ui_auto_folder_tinted_hint
                else R.string.ui_style_inherit to R.string.ui_style_inherit_hint,
            R.string.ui_style_separate to (if(isDock)R.string.ui_dock_separate_hint else R.string.ui_folder_separate_hint))
        fun current()=when {
            automaticFolder -> FolderSettingsKeys.automaticMode(bool(scope.own),bool(SettingsProvider.KEY_AUTO_FOLDER_TINT))
            bool(if(isDock)SettingsProvider.KEY_DOCK_AUTO_APPEARANCE else transparentKey) -> 0
            bool(scope.own) -> 2
            else -> 1
        }
        fun choose(mode:Int){
            if(mode==current())return
            val appearance=if(isDock)SettingsProvider.KEY_DOCK_AUTO_APPEARANCE else transparentKey
            if(automaticFolder)save(scope.own,mode==FolderSettingsKeys.CUSTOM) {
                if(mode!=FolderSettingsKeys.CUSTOM)putBoolean(SettingsProvider.KEY_AUTO_FOLDER_TINT,mode==FolderSettingsKeys.MATCH_ICONS)
            }
            else if(mode==0)save(appearance,true)
            else save(scope.own,mode==2) {
                putBoolean(appearance,false)
            }
            refreshControls()
        }
        if(useCoui){
            val panel=column()
            val entry=labeledChoiceRow(title,options.mapIndexed {index,option -> index to option.first},::current,::choose)
            add(panel,entry)
            val description=text("",13f,muted=true).apply {setPaddingRelative(dp(16),0,dp(16),dp(16))}
            fun update(){description.setText(options[current()].second)}
            update()
            refreshers.add(::update)
            add(panel,description)
            gate(panel,::master)
            add(content,card(panel),top=top,bottom=12)
        }else{
            add(content,text(getString(title),16f,bold=true),top=top,bottom=10)
            options.forEachIndexed {index,(label,description) ->
                val option=ModeChoiceCard(this,getString(label),getString(description))
                fun update(){option.chosen=index==current()}
                update()
                refreshers.add(::update)
                option.setOnClickListener {haptic(it);choose(index)}
                gate(option,::master)
                add(content,option,bottom=if(index==options.lastIndex)12 else 8)
            }
        }
        val controls=column()
        fun selection(){ controls.visibility=if(current()==2)View.VISIBLE else View.GONE }
        selection()
        refreshers.add {selection()}
        gate(controls,allowed)
        if(!status)space(controls,8)
        scopedStyleSelector(controls,scope,allowed)
        val standard=column()
        val winter=column()
        if(android.os.Build.VERSION.SDK_INT>=33)addChristmasSettings(winter,allowed,collapsible=!useCoui)
        fun syncMaterial(){
            val isWinter=android.os.Build.VERSION.SDK_INT>=33 &&
                number(scope.key(SettingsProvider.KEY_BLUR_STYLE))==SettingsProvider.BLUR_STYLE_CHRISTMAS
            winter.visibility=if(isWinter)View.VISIBLE else View.GONE
        }
        refreshers.add(::syncMaterial)
        syncMaterial()
        add(controls,winter)
        if(useCoui){
            val blurGroup=column()
            val radiusKey=scope.key(SettingsProvider.KEY_BLUR_RADIUS_ENABLED)
            val toneKey=scope.key(SettingsProvider.KEY_BLUR_TONE_ENABLED)
            flatSlider(blurGroup,R.string.ui_blur_radius,scope.key(SettingsProvider.KEY_BLUR_RADIUS),
                maximum=50,suffix="",parentKey=radiusKey)
            if(bool(SettingsProvider.KEY_DEVELOPER_MODE)){
                flatSlider(blurGroup,R.string.ui_blur_quality,scope.key(SettingsProvider.KEY_BLUR_QUALITY),
                    hint=R.string.ui_blur_quality_hint,parentKey=radiusKey)
            }
            for((label,key) in listOf(R.string.ui_plate_opacity to SettingsProvider.KEY_BG_OPACITY,
                R.string.ui_blur_saturation to SettingsProvider.KEY_BLUR_SATURATION,
                R.string.ui_blur_vibrancy to SettingsProvider.KEY_BLUR_VIBRANCY,
                R.string.ui_blur_brightness to SettingsProvider.KEY_BLUR_LIGHTENING)){
                val max=if(key==SettingsProvider.KEY_BLUR_SATURATION || key==SettingsProvider.KEY_BLUR_VIBRANCY)200 else 100
                val neutral=when(key){
                    SettingsProvider.KEY_BLUR_SATURATION,SettingsProvider.KEY_BLUR_VIBRANCY -> 100
                    SettingsProvider.KEY_BLUR_LIGHTENING -> 50
                    else -> 0
                }
                val hintRes=if(key==SettingsProvider.KEY_BLUR_SATURATION && status)R.string.ui_blur_saturation_hint else null
                flatSlider(blurGroup,label,scope.key(key),maximum=max,neutral=neutral,hint=hintRes,parentKey=toneKey)
            }
            gate(blurGroup,allowed)
            addIconSettingsGroup(standard,R.string.ui_background_blur,blurGroup)
        }else{
            effectGroup(standard,getString(R.string.ui_blur),scope.key(SettingsProvider.KEY_BLUR_RADIUS_ENABLED),
                getString(R.string.ui_blur_radius),scope.key(SettingsProvider.KEY_BLUR_RADIUS),max=50,allowed=allowed,suffix="") {details ->
                if(bool(SettingsProvider.KEY_DEVELOPER_MODE))add(details,slider(getString(R.string.ui_blur_quality),scope.key(SettingsProvider.KEY_BLUR_QUALITY),0,100,"%"))
            }
            val tone=column()
            val details=column().apply {visibility=View.GONE}
            add(tone,switchRow(getString(R.string.ui_blur_tone),scope.key(SettingsProvider.KEY_BLUR_TONE_ENABLED),expanded=false){open -> reveal(details,open)})
            gate(details){allowed() && bool(scope.key(SettingsProvider.KEY_BLUR_TONE_ENABLED))}
            for((label,key) in listOf(R.string.ui_plate_opacity to SettingsProvider.KEY_BG_OPACITY,
                R.string.ui_blur_saturation to SettingsProvider.KEY_BLUR_SATURATION,
                R.string.ui_blur_vibrancy to SettingsProvider.KEY_BLUR_VIBRANCY,
                R.string.ui_blur_brightness to SettingsProvider.KEY_BLUR_LIGHTENING)){
                divider(details)
                add(details,slider(getString(label),scope.key(key),0,if(key==SettingsProvider.KEY_BLUR_SATURATION || key==SettingsProvider.KEY_BLUR_VIBRANCY)200 else 100,"%",
                    if(key==SettingsProvider.KEY_BLUR_SATURATION && status)getString(R.string.ui_blur_saturation_hint)else null))
            }
            add(tone,details);add(standard,card(tone,true),top=8,bottom=4)
        }
        add(controls,standard)
        add(content,controls)
    }

    private fun styleCards(parent:LinearLayout,key:String,scoped:Boolean,allowed:()->Boolean) {
        val labels=listOf(R.string.ui_mode_frosted,R.string.ui_mode_liquid,R.string.ui_mode_color,R.string.ui_mode_kyant,R.string.ui_mode_christmas)
        val hints=listOf(R.string.ui_mode_frosted_hint,R.string.ui_mode_liquid_hint,R.string.ui_mode_color_hint,R.string.ui_mode_kyant_hint,R.string.ui_mode_christmas_hint)
        val modes=listOf(SettingsProvider.BLUR_STYLE_FROSTED,
            SettingsProvider.BLUR_STYLE_KYANT,SettingsProvider.BLUR_STYLE_COLOR,SettingsProvider.BLUR_STYLE_CHRISTMAS)
            .filter {(!scoped || it!=SettingsProvider.BLUR_STYLE_COLOR) &&
                (android.os.Build.VERSION.SDK_INT>=33 || it !in setOf(SettingsProvider.BLUR_STYLE_KYANT,SettingsProvider.BLUR_STYLE_CHRISTMAS))}
        if(useCoui){
            val line=kbeChoice(getString(R.string.ui_material_mode),modes.map {it to getString(labels[it])},
                {number(key)}) { mode ->
                if(mode!=number(key)){
                    settingsBody?.let {layoutTransition(it)}
                    if(!scoped)prefs.edit().putBoolean(SettingsProvider.KEY_BLUR_ENABLED,true).apply()
                    save(key,mode)
                    refreshControls()
                }
            }
            gate(line, allowed)
            add(parent, card(line), bottom = 12)
            return
        }
        val content=column().apply {setPadding(dp(16),dp(8),dp(16),dp(12))}
        val line=row()
        line.addView(text(getString(R.string.ui_material_mode),15f,bold=true),LinearLayout.LayoutParams(0,-2,1f))
        val selector=com.google.android.material.button.MaterialButton(this,null,M.attr.materialButtonOutlinedStyle).apply {
            isAllCaps=false;textSize=13f;minHeight=dp(48)
            setIconResource(R.drawable.ic_expand_more)
            iconGravity=com.google.android.material.button.MaterialButton.ICON_GRAVITY_END
            setOnClickListener {anchor ->
                PopupMenu(this@MainActivity,anchor).apply {
                    modes.forEach {index ->menu.add(0,index,index,labels[index])}
                    setOnMenuItemClickListener {item ->
                        if(!scoped)prefs.edit().putBoolean(SettingsProvider.KEY_BLUR_ENABLED,true).apply()
                        save(key,item.itemId);refreshControls();true
                    }
                }.show()
            }
        }
        line.addView(selector,LinearLayout.LayoutParams(-2,-2))
        add(content,line)
        val hint=text("",12f,true)
        add(content,hint,top=4)
        val refresh={val index=number(key).coerceIn(labels.indices);selector.text=getString(labels[index]);hint.text=getString(hints[index])}
        refresh();refreshers.add(refresh)
        gate(content,allowed)
        add(parent,card(content),bottom=12)
    }
    private fun lensControls(parent:LinearLayout,key:(String)->String,allowed:()->Boolean) {
        val kyant=column()
        if(useCoui){
            val details=column()
            kyantFlatSliders(details,key)
            gate(details,allowed)
            addIconSettingsGroup(kyant,R.string.ui_mode_kyant,details)
        }else{
            collapsibleGroup(kyant,getString(R.string.ui_mode_kyant),key(SettingsProvider.KEY_KYANT_WIDTH),expanded=true) {details ->
                kyantSliders(details,key)
            }
        }
        fun kyantSelected()=number(key(SettingsProvider.KEY_BLUR_STYLE))==SettingsProvider.BLUR_STYLE_KYANT
        fun showKyant(){kyant.visibility=if(kyantSelected())View.VISIBLE else View.GONE}
        showKyant()
        refreshers.add(::showKyant)
        gate(kyant){allowed() && kyantSelected()}
        add(parent,kyant,bottom=if(useCoui)0 else 8)
    }
    private val kyantSliderLabels=listOf(R.string.ui_liquid_width,R.string.ui_liquid_distortion,R.string.ui_kyant_highlight,
        R.string.ui_kyant_dispersion,R.string.ui_kyant_vibrancy)

    private fun kyantSliders(parent:LinearLayout,key:(String)->String,onPreview:((Int)->Unit)?=null) {
        for ((base,label) in kyantOpticsKeys.zip(kyantSliderLabels)) {
            add(parent,slider(getString(label),key(base),0,kyantMaximum(base),"%",onPreview=onPreview))
        }
    }
    private fun kyantFlatSliders(parent:LinearLayout,key:(String)->String) {
        for ((base,label) in kyantOpticsKeys.zip(kyantSliderLabels)) {
            val neutral=if(base==SettingsProvider.KEY_KYANT_VIBRANCY)100 else 0
            flatSlider(parent,label,key(base),maximum=kyantMaximum(base),neutral=neutral)
        }
    }
    private fun scopedStyleSelector(parent:LinearLayout,scope:ScopedSettingsKeys,allowed:()->Boolean) {
        styleCards(parent,scope.key(SettingsProvider.KEY_BLUR_STYLE),true,allowed)
        lensControls(parent,scope::key,allowed)
    }

    private fun section(parent:LinearLayout,title:String,subtitle:String,key:String,
        expanded:Boolean,onExpand:(Boolean)->Unit,headerAllowed:()->Boolean,
        contentAllowed:()->Boolean,content:(LinearLayout)->Unit) {
        val group=column()
        val header=row().apply {setPadding(dp(20),dp(16),dp(16),dp(16));minimumHeight=dp(64)}
        val labels=column()
        add(labels,text(title,19f,bold=true))
        if(subtitle.isNotBlank())add(labels,text(subtitle,14f,true),top=6)
        header.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        val control=toggle(title,key);header.addView(control)
        header.setOnClickListener {control.performClick()}
        header.setOnLongClickListener {confirmReset(key);true}
        add(group,header)
        val children=column().apply {setPadding(dp(8),0,dp(8),dp(12))}
        content(children);gate(children,contentAllowed);add(group,children)
        val container=card(group);gate(container,headerAllowed);add(parent,container,bottom=16)
    }

    private fun confirmReset(key:String) {
        if (useCoui) {
            CouiPanel(this).confirm(R.string.ui_reset_defaults, R.string.ui_reset_confirm, R.string.ui_reset) {
                resetToDefaults(resetKeys(key))
            }
            return
        }
        MaterialAlertDialogBuilder(this).setTitle(getString(R.string.ui_reset_defaults))
            .setMessage(getString(R.string.ui_reset_confirm))
            .setNegativeButton(getString(R.string.ui_cancel),null)
            .setPositiveButton(getString(R.string.ui_reset)){_,_->resetToDefaults(resetKeys(key))}.show()
    }

    private fun makeSwitch(label:String,key:String):SquareAction = SquareAction(this,
        if(bool(key))R.drawable.ic_check else R.drawable.ic_close,
        Color.WHITE,controlAccent,label).apply {
        isToggle=true;isChecked=bool(key)
        glyph.imageTintList=ColorStateList.valueOf(if(bool(key))Color.WHITE else secondaryText)
        backgroundTintList=ColorStateList.valueOf(if(bool(key))controlAccent else color(M.attr.colorSurfaceContainerHigh))
        setOnClickListener {
            haptic(it);pulse(it,500)
            val checked=!bool(key)
            animateChecked(checked)
            glyph.imageTintList=ColorStateList.valueOf(if(checked)Color.WHITE else secondaryText)
            backgroundTintList=ColorStateList.valueOf(if(checked)controlAccent else color(M.attr.colorSurfaceContainerHigh))
            save(key,checked)
        }
        toggleViews.add(this to key)
    }
    private fun resetKeys(key: String): List<String> = when (key) {
        AutoIconStyle.BACKGROUND -> AutoIconStyle.switches.keys.filterNot { it == AutoIconStyle.ICON_SNOW }+listOf(AutoIconStyle.BLUR_RADIUS,
            AutoIconStyle.BLUR_LIGHTENING,AutoIconStyle.EDGE_WIDTH,AutoIconStyle.REFRACTION,AutoIconStyle.EDGE_HIGHLIGHT)
        AutoIconStyle.BLUR -> listOf(key,AutoIconStyle.BLUR_RADIUS)
        AutoIconStyle.TONE -> listOf(key,AutoIconStyle.BLUR_LIGHTENING)
        AutoIconStyle.LOCATIONS -> listOf(key,AutoIconStyle.DRAWER,AutoIconStyle.FOLDER_ICONS)
        AutoIconStyle.EDGE_WIDTH -> listOf(key,AutoIconStyle.REFRACTION,AutoIconStyle.EDGE_HIGHLIGHT)
        SettingsProvider.KEY_COLOR_MODE -> listOf(key,
            SettingsProvider.KEY_ICON_COLOR_THEME,
            SettingsProvider.KEY_ICON_APPEARANCE, SettingsProvider.KEY_CLEAR_BRIGHTNESS,
            SettingsProvider.KEY_COLOR_HUE, SettingsProvider.KEY_COLOR_SATURATION, SettingsProvider.KEY_COLOR_BRIGHTNESS) +
            SettingsProvider.colorKeys(false) + SettingsProvider.colorKeys(true) + CustomIconTone.glyphKeys +
            listOf(CustomIconTone.ENABLED,CustomIconTone.BACKDROP_BRIGHTNESS)
        CustomIconTone.ENABLED -> listOf(key)+CustomIconTone.glyphKeys
        SettingsProvider.KEY_APP_WINDOW_TILT -> SettingsProvider.APP_ANIMATION_SWITCHES+
            SettingsProvider.APP_ANIMATION_RANGES.keys
        SettingsProvider.KEY_BLUR_STYLE -> listOf(key,SettingsProvider.KEY_LIQUID_WIDTH,SettingsProvider.KEY_LIQUID_DISTORTION,
            SettingsProvider.KEY_KYANT_MAGNIFIER,SettingsProvider.KEY_KYANT_CONTROL_CENTER)+kyantOpticsKeys
        SettingsProvider.KEY_BLUR_ENABLED -> listOf(key, SettingsProvider.KEY_BLUR_STYLE,SettingsProvider.KEY_BLUR_QUALITY,SettingsProvider.KEY_LIQUID_WIDTH,SettingsProvider.KEY_LIQUID_DISTORTION,SettingsProvider.KEY_BLUR_RADIUS_ENABLED, SettingsProvider.KEY_BLUR_TONE_ENABLED, SettingsProvider.KEY_BLUR_LOCATIONS_ENABLED, SettingsProvider.KEY_BLUR_RADIUS,
            SettingsProvider.KEY_BG_OPACITY, SettingsProvider.KEY_DRAWER_BLUR_ENABLED,
            SettingsProvider.KEY_FOLDER_BLUR_ENABLED, SettingsProvider.KEY_LIVE_FPS, SettingsProvider.KEY_SWIPE_FPS,
            SettingsProvider.KEY_BLUR_SATURATION,SettingsProvider.KEY_BLUR_VIBRANCY,SettingsProvider.KEY_BLUR_LIGHTENING)
        SettingsProvider.KEY_FOLDER_BLUR_ENABLED -> listOf(key,SettingsProvider.KEY_AUTO_FOLDER_TINT,
            SettingsProvider.KEY_CUSTOM_FOLDER_TRANSPARENT,FolderSettingsKeys.OWN)+FolderSettingsKeys.keys
        com.cosmod.launcherglass.util.LogoColor.ENABLED -> listOf(key)+com.cosmod.launcherglass.util.LogoColor.controls
        SettingsProvider.KEY_DOCK_ENABLED -> listOf(key,SettingsProvider.KEY_DOCK_AUTO_LENGTH,SettingsProvider.KEY_DOCK_SIDE_PADDING,
            SettingsProvider.KEY_DOCK_VERTICAL_PADDING,SettingsProvider.KEY_DOCK_RADIUS,
            SettingsProvider.KEY_DOCK_AUTO_APPEARANCE,DockSettingsKeys.OWN)+DockSettingsKeys.keys
        // The size group of the dock resets its three sliders together.
        SettingsProvider.KEY_DOCK_SIDE_PADDING -> listOf(key,SettingsProvider.KEY_DOCK_VERTICAL_PADDING,SettingsProvider.KEY_DOCK_RADIUS)
        SettingsProvider.KEY_PHOTO_WIDGET_BLUR -> WidgetSettings.allKeys.toList()
        SettingsProvider.KEY_DESIGN_ENABLED -> listOf(key,
            SettingsProvider.KEY_GLYPH_STROKE_WIDTH,
            SettingsProvider.KEY_GLYPH_STROKE_BRIGHTNESS,
            SettingsProvider.KEY_GLYPH_BOTTOM_SHADE_ENABLED, SettingsProvider.KEY_GLYPH_BOTTOM_SHADE,
            SettingsProvider.KEY_GLYPH_STROKE, SettingsProvider.KEY_GLYPH_STROKE_OPACITY, SettingsProvider.KEY_ICON_STROKE,
            SettingsProvider.KEY_STROKE_OPACITY, SettingsProvider.KEY_GLYPH_SHADOW,
            SettingsProvider.KEY_SHADOW_OPACITY, SettingsProvider.KEY_VOLUME_ENABLED,
            SettingsProvider.KEY_GRADIENT_OPACITY)
        SettingsProvider.KEY_GLYPH_STROKE -> listOf(key, SettingsProvider.KEY_GLYPH_STROKE_OPACITY,
            SettingsProvider.KEY_GLYPH_STROKE_WIDTH,
            SettingsProvider.KEY_GLYPH_STROKE_BRIGHTNESS)
        SettingsProvider.KEY_ICON_STROKE -> listOf(key, SettingsProvider.KEY_STROKE_OPACITY)
        SettingsProvider.KEY_GLYPH_SHADOW -> listOf(key, SettingsProvider.KEY_SHADOW_OPACITY)
        SettingsProvider.KEY_GLYPH_BOTTOM_SHADE_ENABLED -> listOf(key, SettingsProvider.KEY_GLYPH_BOTTOM_SHADE)
        SettingsProvider.KEY_BLUR_RADIUS_ENABLED -> listOf(key,SettingsProvider.KEY_BLUR_RADIUS,SettingsProvider.KEY_BLUR_QUALITY,SettingsProvider.KEY_LIVE_FPS)
        SettingsProvider.KEY_BLUR_TONE_ENABLED -> listOf(key,SettingsProvider.KEY_BG_OPACITY,
            SettingsProvider.KEY_BLUR_SATURATION,SettingsProvider.KEY_BLUR_VIBRANCY,SettingsProvider.KEY_BLUR_LIGHTENING)
        SettingsProvider.KEY_BLUR_LOCATIONS_ENABLED -> listOf(key,SettingsProvider.KEY_DRAWER_BLUR_ENABLED,SettingsProvider.KEY_FOLDER_ICONS_BLUR_ENABLED)
        SettingsProvider.KEY_VOLUME_ENABLED -> listOf(key, SettingsProvider.KEY_GRADIENT_OPACITY)
        else -> ScopedSettingsKeys.scopeOf(key)?.let {scope -> when(ScopedSettingsKeys.baseOf(key)) {
            SettingsProvider.KEY_BLUR_TONE_ENABLED -> listOf(key)+listOf(SettingsProvider.KEY_BG_OPACITY,SettingsProvider.KEY_BLUR_SATURATION,
                SettingsProvider.KEY_BLUR_VIBRANCY,SettingsProvider.KEY_BLUR_LIGHTENING).map(scope::key)
            SettingsProvider.KEY_BLUR_RADIUS_ENABLED -> listOf(key,scope.key(SettingsProvider.KEY_BLUR_RADIUS),scope.key(SettingsProvider.KEY_BLUR_QUALITY))
            else -> null
        }} ?: listOf(key)
    }
    private fun resetButton(key:String):View {
        val keys=resetKeys(key)
        val button=SquareAction(this,R.drawable.ic_restart,primary,color(M.attr.colorSurfaceContainerHigh),
            getString(R.string.ui_reset_hold))
        var holding=false
        var completed=false
        var started=0L
        var lastHoldTick=0L
        fun cancel() {
            if(!holding)return
            holding=false
            button.isPressed=false
            button.glyph.animate().rotation(0f).setDuration(198).setInterpolator(CherryMotion).start()
            (button.parent as? ConnectedActions)?.release()
            button.parent?.requestDisallowInterceptTouchEvent(false)
        }
        val tick=object:Runnable {
            override fun run() {
                if(!holding)return
                if(!button.isAttachedToWindow || !button.isEnabled) { cancel();return }
                val now=SystemClock.uptimeMillis()
                if(now-lastHoldTick>=65L){haptic(button,true);lastHoldTick=now}
                val progress=((now-started)/1500f).coerceIn(0f,1f)
                button.glyph.rotation=-360f*CherryMotion.getInterpolation(progress)
                (button.parent as? ConnectedActions)?.hold(button,progress)
                if(progress>=1f) {
                    holding=false;completed=true
                    // Synchronize the existing views. Never detach or fade the
                    // page: that caused the whole interface to blink on reset.
                    resetToDefaults(keys)
                    haptic(button)
                    button.glyph.animate().rotation(-720f).setDuration(198).setInterpolator(CherryMotion)
                        .withEndAction { button.glyph.rotation=0f }.start()
                    (button.parent as? ConnectedActions)?.release()
                } else button.postDelayed(this,16)
            }
        }
        button.setOnTouchListener { view,event ->
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if(!view.isEnabled)return@setOnTouchListener false
                    holding=true;completed=false;started=SystemClock.uptimeMillis();lastHoldTick=started
                    button.removeCallbacks(tick)
                    button.glyph.animate().cancel();button.glyph.rotation=0f
                    view.isPressed=true;view.parent?.requestDisallowInterceptTouchEvent(true)
                    haptic(view,true);button.post(tick)
                }
                MotionEvent.ACTION_MOVE -> if(event.x<0 || event.y<0 || event.x>view.width || event.y>view.height) cancel()
                MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN -> {
                    if(!completed)cancel()
                    view.isPressed=false;view.parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            true
        }
        button.setOnClickListener { /* A short tap deliberately cannot reset values. */ }
        cancelHolds.add { cancel();button.removeCallbacks(tick) }
        resets.add(button to keys)
        return button
    }
    private fun switchRow(label: String, key: String, subtitle: CharSequence? = null,
        expanded: Boolean = false, onExpand: ((Boolean) -> Unit)? = null): LinearLayout {
        if (useCoui) return couiSwitchRow(label, key, subtitle, expanded, onExpand)
        val wrapper = column()
        val line = row().apply { setPadding(dp(16),dp(12),dp(8),dp(12)); minimumHeight = dp(72) }
        val labels = column()
        add(labels, text(label, 16f, bold = key == SettingsProvider.KEY_ENABLED))
        if (subtitle != null && (key == SettingsProvider.KEY_ENABLED || key == SettingsProvider.KEY_STATIC_ANIMATION_BLUR))
            add(labels,text(subtitle,12f,true),5)
        line.addView(labels, LinearLayout.LayoutParams(0,-2,1f))
        val toggle = makeSwitch(label, key)
        val actions=mutableListOf<View>(resetButton(key),toggle)
        if (onExpand != null) actions.add(expandButton(expanded,label) { open ->
            onExpand(open)
        })
        line.addView(ConnectedActions(this,actions))
        add(wrapper,line)

        labels.isClickable = true; labels.isFocusable = true
        labels.contentDescription = label
        labels.setOnClickListener { toggle.performClick() }
        return wrapper
    }

    private fun expandButton(expanded: Boolean, label: String, action: (Boolean) -> Unit): View {
        var open = expanded
        if (useCoui) return CouiIconButton(this, secondaryText, Color.TRANSPARENT).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) }
            setImageResource(R.drawable.ic_expand_more)
            glyph.rotation = if (open) -180f else 0f
            fun updateLabel() {
                contentDescription = "$label, ${getString(if (open) R.string.ui_collapse else R.string.ui_expand)}"
            }
            updateLabel()
            setOnClickListener {
                haptic(it)
                open = !open
                glyph.animate().rotation(if (open) -180f else 0f).setDuration(180)
                    .setInterpolator(CherryMotion).start()
                updateLabel()
                action(open)
            }
        }
        val arrow = AppCompatImageView(this).apply {
            setImageResource(R.drawable.ic_expand_more)
            imageTintList=ColorStateList.valueOf(if(useCoui)primary else color(M.attr.colorOnSecondaryContainer))
            rotation=if(open)-180f else 0f
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        return FrameLayout(this).apply {
            layoutParams=LinearLayout.LayoutParams(dp(40),dp(48)).apply { leftMargin=dp(4) }
            background=RippleDrawable(ColorStateList.valueOf(((primary and 0x00ffffff) or 0x20000000)),GradientDrawable().apply {
                setColor(color(M.attr.colorSecondaryContainer))
                cornerRadius=dp(12).toFloat()
            },null)
            addView(arrow,FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER))
            isFocusable=true
            contentDescription="$label, ${if(open) getString(R.string.ui_collapse) else getString(R.string.ui_expand)}"
            fun activate() {
                haptic(this)
                open=!open
                arrow.animate().cancel()
                val group=parent as? ConnectedActions
                group?.pulse(this,500)
                arrow.animate().rotation(if (open) -180f else 0f).setDuration(180)
                    .setInterpolator(android.view.animation.PathInterpolator(.2f, 0f, 0f, 1f)).start()
                contentDescription="$label, ${if(open) getString(R.string.ui_collapse) else getString(R.string.ui_expand)}"
                action(open)
            }
            setOnClickListener { activate() }
        }
    }

    private class FlatSliderBinding(
        val read: () -> Int,
        val default: Int,
        val commit: (Int) -> Unit,
        val format: (Int) -> String
    )

    private fun flatSlider(parent:LinearLayout,label:Int,key:String,maximum:Int=100,minimum:Int=0,suffix:String="%",
        neutral:Int=0,hint:Int?=null,parentKey:String?=null,groupKey:String?=null,showSavedWhenOff:Boolean=false,
        signed:Boolean=false,formatter:((Int)->String)?=null) {
        val binary=maximum==1
        val default=when {
            !showSavedWhenOff && groupKey!=null && !SettingsDefaults.boolean(groupKey) -> neutral
            binary -> if(SettingsDefaults.boolean(key))1 else 0
            else -> SettingsDefaults.integer(key)
        }
        val binding=FlatSliderBinding(
            read = {
                when {
                    !showSavedWhenOff && (parentKey!=null && !bool(parentKey) || groupKey!=null && !bool(groupKey)) -> neutral
                    binary -> if(bool(key))1 else 0
                    else -> number(key)
                }
            },
            default = default,
            commit = { value ->
                val stored=if(binary)value!=0 else value
                save(key,stored) { if(parentKey!=null && !showSavedWhenOff)enableFlatSlider(parentKey,groupKey) }
                refreshControls()
            },
            format = {
                when {
                    formatter != null -> formatter(it)
                    binary -> getString(if(it==0)R.string.ui_coui_off else R.string.ui_coui_on)
                    !signed && minimum<0 && it==minimum -> getString(R.string.ui_auto_icons_auto)
                    else -> "${if(signed && it>0)"+" else ""}$it$suffix"
                }
            }
        )
        if(parent.childCount>0)divider(parent)
        add(parent,slider(getString(label),key,minimum,maximum,suffix,hint?.let { getString(it) },flat=binding,centered=signed))
    }

    private fun SharedPreferences.Editor.enableFlatSlider(parentKey:String,groupKey:String?) {
        val parentWasOff=!bool(parentKey)
        // Existing installs and presets can still have the old switches off.
        // Activating one row must not restore the old values of its siblings.
        if(parentWasOff){
            val groups=when(parentKey) {
                SettingsProvider.KEY_DESIGN_ENABLED -> listOf(SettingsProvider.KEY_ICON_STROKE,
                    SettingsProvider.KEY_GLYPH_STROKE,SettingsProvider.KEY_GLYPH_BOTTOM_SHADE_ENABLED,
                    SettingsProvider.KEY_GLYPH_SHADOW,SettingsProvider.KEY_VOLUME_ENABLED)
                AutoIconStyle.BACKGROUND -> listOf(AutoIconStyle.BLUR,AutoIconStyle.TONE,AutoIconStyle.LOCATIONS)
                else -> emptyList()
            }
            groups.forEach { putBoolean(it,false) }
            putBoolean(parentKey,true)
        }
        if(groupKey!=null && (parentWasOff || !bool(groupKey))){
            when(groupKey){
                AutoIconStyle.TONE -> {
                    putInt(AutoIconStyle.OPACITY,-1)
                    putInt(AutoIconStyle.PLATE_SATURATION,100)
                    putInt(AutoIconStyle.BACKDROP_VIBRANCY,100)
                    putInt(AutoIconStyle.BLUR_LIGHTENING,50)
                }
                AutoIconStyle.LOCATIONS -> {
                    putBoolean(AutoIconStyle.DRAWER,false)
                    putBoolean(AutoIconStyle.FOLDER_ICONS,false)
                }
            }
            putBoolean(groupKey,true)
        }
    }

    private fun slider(label: String, key: String, min: Int, max: Int, suffix: String, hint: String? = null,
        restore: Boolean = false, onPreview: ((Int) -> Unit)? = null, flat:FlatSliderBinding?=null,
        centered:Boolean=false): LinearLayout {
        val compact=flat!=null
        val group=column().apply {
            setPaddingRelative(dp(16),dp(if(compact)2 else 10),dp(16),dp(if(compact)3 else 6))
        }
        val labels=if(compact)LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL} else row()
        val name=text(label,if(useCoui)16f else 14f)
        val title=if(compact) LinearLayout(this).apply {
            gravity=Gravity.CENTER_VERTICAL
            addView(name,LinearLayout.LayoutParams(-2,-2,1f))
        }else null
        val titleView=if(title==null)name else FrameLayout(this).apply {
            addView(title,FrameLayout.LayoutParams(-2,-2,Gravity.START or Gravity.CENTER_VERTICAL))
        }
        labels.addView(titleView,LinearLayout.LayoutParams(0,-2,1f))
        fun formatted(n:Int)=flat?.format?.invoke(n) ?: "${if(min<0 && n>0)"+" else ""}$n$suffix"
        fun current()=flat?.read?.invoke() ?: number(key)
        val value = text(formatted(current()),14f,bold = !useCoui).apply {
            setTextColor(if(useCoui)secondaryText else primary)
            gravity=Gravity.END
            if(compact)minWidth=dp(52)else setPadding(dp(12),0,0,0)
        }
        labels.addView(value)
        if (restore) labels.addView(text(getString(R.string.ui_reset), 14f).apply {
            setPaddingRelative(dp(12), 0, 0, 0)
            minimumHeight = dp(40)
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(primary)
            setOnClickListener { haptic(it); resetToDefaults(listOf(key)) }
        })
        add(group, labels)
        if(hint != null) add(group, text(hint,12f,true),if(compact)0 else 6)
        val control = CouiSlider(this).apply {
            valueFrom = min.toFloat(); valueTo = max.toFloat(); stepSize = 1f
            startFromMiddle=centered
            this.value = current().coerceIn(min,max).toFloat()
            contentDescription = label
        }
        if(flat!=null && title!=null){
            title.addView(androidx.appcompat.widget.AppCompatImageButton(this).apply {
                setImageResource(R.drawable.ic_restart)
                imageTintList=ColorStateList.valueOf(secondaryText)
                contentDescription=getString(R.string.ui_reset_slider,label)
                isFocusable=true
                isClickable=true
                scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
                setPadding(dp(11),dp(11),dp(11),dp(11))
                rowRipple(this)
                setOnClickListener {
                    haptic(it)
                    control.discardPendingChange()
                    flat.commit(flat.default)
                }
            },LinearLayout.LayoutParams(dp(38),dp(38)).apply {marginStart=dp(2)})
        }
        refreshers.add {
            if(!control.isEditing) {
                val selected=current()
                control.value=selected.coerceIn(min,max).toFloat()
                value.text=formatted(selected)
            }
        }
        control.onValueChanged = { changed ->
            val n = changed.roundToInt(); value.text = formatted(n)
            // Tracking only moves the thumb and value. Live previews opt in.
            if(onPreview!=null){
                if(flat==null)prefs.edit().putInt(key,n).apply()
                onPreview(n)
            }
        }
        control.onFinish = {
            if(flat==null)save(key,it.roundToInt()) else flat.commit(it.roundToInt())
        }
        add(group,control)
        return group
    }
    private fun effectGroup(parent: LinearLayout, label: String, switchKey: String, sliderLabel: String, sliderKey: String,
        max: Int = 100, allowed: () -> Boolean, hint: String? = null, min: Int = 0, suffix: String = "%",
        onPreview: ((Int) -> Unit)? = null,
        extra: ((LinearLayout) -> Unit)? = null) {
        val group = column()
        val details=column().apply { visibility=View.GONE }
        divider(details)
        val control = slider(sliderLabel,sliderKey,min,max,suffix,hint,onPreview=onPreview)
        gate(control) { allowed() && bool(switchKey) }
        add(details,control)
        extra?.invoke(details)
        add(group, switchRow(label,switchKey,expanded=false) { open ->
            reveal(details,open)
        })
        add(group,details)
        add(parent,card(group,true),top=8,bottom=4)
    }

    /** Experimental variants for plate-less picture icons (games, photos, gradients). */
    private fun artworkIcons(parent:LinearLayout){
        add(parent,text(getString(R.string.ui_artwork_icons),16f,true).apply {setPadding(dp(20),dp(12),dp(20),0)})
        val control=slider(getString(R.string.ui_artwork_transparency),SettingsProvider.KEY_ARTWORK_TRANSPARENCY,0,100,"%")
        gate(control){bool(SettingsProvider.KEY_DEVELOPER_MODE)}
        add(parent,control)
        add(parent,text(getString(R.string.ui_artwork_icons_hint),12f,true).apply {setPadding(dp(20),0,dp(20),dp(16))})
    }

    private fun openTelegram() {
        try {startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://t.me/CherryPickIcons")))}
        catch(_:ActivityNotFoundException){Toast.makeText(this,R.string.ui_telegram_error,Toast.LENGTH_SHORT).show()}
    }

    private fun openSupport() {
        try {startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://pay.cloudtips.ru/p/e6230fb4")))}
        catch(_:Exception){Toast.makeText(this,getString(R.string.ui_link_error),Toast.LENGTH_SHORT).show()}
    }

    private fun shareReport(button: View, label: TextView) = shareReport { busy ->
        button.isEnabled = !busy
        label.setText(if(busy)R.string.ui_report_creating else R.string.ui_logs)
    }

    private fun shareReport(progress:(Boolean)->Unit) {
        progress(true)
        executor.execute {
            try {
                val file = com.cosmod.launcherglass.util.DiagnosticReport.create(this, prefs)
                val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.logs", file)
                runOnUiThread {
                    progress(false)
                    if (!isFinishing && !isDestroyed) {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, "CherryPick Icons ${BuildConfig.VERSION_NAME} report")
                            clipData = ClipData.newUri(contentResolver, file.name, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(send, getString(R.string.ui_share_logs)))
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    progress(false)
                    if (!isFinishing && !isDestroyed) Toast.makeText(this,
                        getString(R.string.ui_log_error, error.message.orEmpty()), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun buildSettings(body: LinearLayout) {
        if(useCoui)add(body,ComposeView(this).apply {
            setContent {
                KbeTheme(interfaceGlass,snowSurfaces) {
                    io.github.suqi8.coui.kmp.basic.Card(insideMargin=androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        io.github.suqi8.coui.kmp.basic.CardListGroup {
                            item {
                                io.github.suqi8.coui.kmp.preference.SwitchPreference(
                                    title=getString(R.string.ui_kbe_material),checked=interfaceGlass,
                                    onCheckedChange={ interfaceGlass=it;interfacePrefs.edit().putBoolean("glass",it).apply() })
                            }
                            item {
                                io.github.suqi8.coui.kmp.preference.SwitchPreference(
                                    title=getString(R.string.ui_kbe_snow),checked=interfaceSnow,
                                    onCheckedChange={ interfaceSnow=it;interfacePrefs.edit().putBoolean("snow",it).apply();updateInterfaceSnow() })
                            }
                            item {
                                io.github.suqi8.coui.kmp.preference.SwitchPreference(
                                    title=getString(R.string.ui_kbe_melody),checked=interfaceMelody,
                                    onCheckedChange={
                                        interfaceMelody=it;interfacePrefs.edit().putBoolean("melody",it).apply()
                                        if(!it)bannerSound.stop()
                                    })
                            }
                        }
                    }
                }
            }
        },bottom=16)
        val locales = listOf(null) + UiLanguage.supported(this)
        val languages = locales.mapIndexed { index, locale ->
            index to (locale?.let(UiLanguage::displayName) ?: getString(R.string.ui_language_system))
        }
        val language = kbeChoice(getString(R.string.ui_language), languages,
            { locales.indexOf(UiLanguage.selected(this)).coerceAtLeast(0) }, icon = R.drawable.ic_language) { index ->
            val locale = locales[index]
            if (locale != UiLanguage.selected(this)) UiLanguage.choose(this, locale)
        }
        if (useCoui) {
            val palettes = listOf(SettingsPalette.CHERRYPICK to "CherryPick",
                SettingsPalette.SYSTEM to getString(R.string.ui_language_system), SettingsPalette.COUI to "COUI")
            val palette = kbeChoice(getString(R.string.ui_color_scheme), palettes.mapIndexed { index, (_, label) -> index to label },
                { palettes.indexOfFirst { it.first == settingsPaletteChoice } }, icon = R.drawable.ic_color_scheme) { index ->
                val selected = palettes[index].first
                if (selected != settingsPaletteChoice) {
                    interfacePrefs.edit().putString("color_scheme", selected.key).apply()
                    recreate()
                }
            }
            val theme=kbeChoice(getString(R.string.ui_kbe_theme),listOf(
                0 to getString(R.string.ui_language_system),1 to getString(R.string.ui_icons_light),
                2 to getString(R.string.ui_icons_dark)),{interfaceTheme}) { selected ->
                if(selected!=interfaceTheme){
                    interfacePrefs.edit().putInt("theme",selected).apply()
                    recreate()
                }
            }
            settingsGroup(body,language,palette,theme)
        } else settingsGroup(body,language)
        val legacyLabel = getString(R.string.ui_legacy_interface)
        val legacyHint = getString(R.string.ui_legacy_interface_hint)
        val interfaceOption = if (useCoui) couiSwitchRow(legacyLabel, SettingsProvider.KEY_LEGACY_INTERFACE,
            legacyHint, false, null) else row().apply {
                setPadding(dp(16), dp(12), dp(12), dp(12))
                val labels = column()
                add(labels, text(legacyLabel))
                add(labels, text(legacyHint, 13f, true), top = 4)
                addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                addView(makeSwitch(legacyLabel, SettingsProvider.KEY_LEGACY_INTERFACE))
            }
        val groupInset = if (useCoui) CouiGeometry.GROUP_INSET_DP else 0
        add(body, card(interfaceOption, contentInset = groupInset), bottom = 12)
        if (useCoui) {
            add(body, card(sectionEntry(R.string.ui_developer_mode,SettingsScreen.DEVELOPER),
                contentInset = groupInset), bottom = 12)
        } else {
            category(body,R.string.ui_developer_mode,R.string.ui_nav_developer_hint,SettingsScreen.DEVELOPER)
        }
        val bootRestart=column()
        add(bootRestart,switchRow(getString(R.string.ui_boot_restart),SettingsProvider.KEY_BOOT_RESTART))
        val textInset = dp(if (useCoui) 16 else 20)
        add(bootRestart,text(getString(R.string.ui_boot_restart_hint),12f,true).apply {setPadding(textInset,0,textInset,dp(12))})
        divider(bootRestart)
        val bootToast=switchRow(getString(R.string.ui_boot_restart_toast),SettingsProvider.KEY_BOOT_RESTART_TOAST)
        gate(bootToast){bool(SettingsProvider.KEY_BOOT_RESTART)}
        add(bootRestart,bootToast)
        add(body,card(bootRestart,contentInset=groupInset),bottom=12)
        add(body,card(column().apply {
            add(this,switchRow(getString(R.string.ui_hide_home_gesture_bar),SettingsProvider.KEY_HIDE_HOME_GESTURE_BAR))
            add(this,text(getString(R.string.ui_hide_home_gesture_bar_hint),12f,true).apply {setPadding(textInset,0,textInset,dp(if (useCoui) 8 else 16))})
        },contentInset=groupInset),bottom=12)
        val resetLabel=text(getString(R.string.ui_reset_all_settings),16f).apply {
            setTextColor(if (useCoui) ContextCompat.getColor(context, R.color.coui_destructive) else color(M.attr.colorError))
        }
        val resetEntry=if(useCoui)couiValueRow(resetLabel) {confirmResetAll(it)}
            else row().apply {
                minimumHeight=dp(56);setPadding(dp(20),dp(12),dp(20),dp(12))
                addView(resetLabel);isFocusable=true;setOnClickListener {confirmResetAll(it)}
            }
        add(body,card(resetEntry,contentInset=groupInset),top=8,bottom=12)
    }
    private fun confirmResetAll(source:View) {
        fun resetAll() {
            source.isEnabled=false
            executor.execute {
                val success=runCatching {
                    SettingsReset.apply(prefs)
                    WallpaperProfiles.clearSaved(this)
                    contentResolver.notifyChange(SettingsProvider.CONTENT_URI,null)
                    SuUtil.restartLauncher()
                }.isSuccess
                runOnUiThread {
                    source.isEnabled=true
                    Toast.makeText(this,if(success)R.string.ui_reset_all_done else R.string.ui_reset_all_error,Toast.LENGTH_LONG).show()
                    if(success)recreate()
                }
            }
        }
        if (useCoui) {
            CouiPanel(this).confirm(R.string.ui_reset_all_settings, R.string.ui_reset_all_settings_message,
                R.string.ui_reset, ::resetAll)
            return
        }
        val dialog=MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ui_reset_all_settings)
            .setMessage(R.string.ui_reset_all_settings_message)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.ui_reset) {_,_ -> resetAll()}.create()
        dialog.setOnShowListener {dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setTextColor(color(M.attr.colorError))}
        dialog.show()
    }
    private fun developerLogoColor(parent: LinearLayout) {
        val logo = com.cosmod.launcherglass.util.LogoColor
        val controls = column()
        val labels = listOf(R.string.ui_auto_icons_hue,R.string.ui_auto_icons_saturation,R.string.ui_blur_brightness)
        val bands = mutableListOf<ColorBand>()
        fun update(){
            controls.visibility=if(bool(logo.ENABLED))View.VISIBLE else View.GONE
            bands.forEach {it.setColor(number(logo.HUE),number(logo.SATURATION),number(logo.BRIGHTNESS))}
        }
        for((component,key) in logo.controls.withIndex()){
            val band=ColorBand(this,component,compact=true,insetDp=16f).apply {
                contentDescription=getString(labels[component])
                onChange={value,finished ->
                    if(finished)save(key,value) else prefs.edit().putInt(key,value).apply()
                    update()
                }
            }
            bands.add(band)
            add(controls,band)
        }
        add(parent,switchRow(getString(R.string.ui_developer_logo_color),logo.ENABLED))
        add(parent,controls)
        update()
        refreshers.add(::update)
    }

    private fun buildDeveloperSettings(body:LinearLayout){
        val developer=column()
        add(developer,switchRow(getString(R.string.ui_developer_mode),SettingsProvider.KEY_DEVELOPER_MODE))
        val developerOptions=column()
        fun group(title: Int? = null, build: (LinearLayout) -> Unit) {
            if (useCoui && title != null) groupHeading(developerOptions, title)
            if (!useCoui) divider(developerOptions)
            val controls = column()
            build(controls)
            add(developerOptions, if (useCoui) card(controls, contentInset = CouiGeometry.GROUP_INSET_DP)
                else controls, bottom = if (useCoui) 12 else 0)
        }
        val christmas=android.os.Build.VERSION.SDK_INT>=33 && number(AutoIconStyle.MATERIAL)==AutoIconStyle.CHRISTMAS
        if(!christmas){
            val haze=switchRow(getString(R.string.ui_ios_haze),SettingsProvider.KEY_HAZE_ENABLED,getString(R.string.ui_ios_haze_hint))
            gate(haze){android.os.Build.VERSION.SDK_INT>=33}
            group(R.string.ui_background_blur) { controls -> add(controls,haze) }
        }
        group(R.string.ui_developer_music_island) { controls ->
            add(controls, switchRow(getString(R.string.ui_music_island_expansion), SettingsProvider.KEY_MUSIC_ISLAND_EXPANSION,
                getString(R.string.ui_music_island_expansion_hint)))
            if (useCoui) divider(controls)
            add(controls, switchRow(getString(R.string.ui_music_island_blur), SettingsProvider.KEY_MUSIC_ISLAND_BLUR))
            if (useCoui) divider(controls)
            add(controls, switchRow(getString(R.string.ui_music_island_glow), SettingsProvider.KEY_MUSIC_ISLAND_GLOW))
            if (useCoui) divider(controls)
            add(controls, slider(getString(R.string.ui_music_island_outer), SettingsProvider.KEY_MUSIC_ISLAND_OUTER, 0, 48, "dp"))
            add(controls, slider(getString(R.string.ui_music_island_content_x), SettingsProvider.KEY_MUSIC_ISLAND_CONTENT_X, 0, 48, "dp"))
            add(controls, slider(getString(R.string.ui_music_island_content_y), SettingsProvider.KEY_MUSIC_ISLAND_CONTENT_Y, 0, 48, "dp"))
            add(controls, slider(getString(R.string.ui_music_island_radius), SettingsProvider.KEY_MUSIC_ISLAND_RADIUS, 0, 48, "dp"))
        }
        group(R.string.ui_dock) { controls ->
            add(controls, slider(getString(R.string.ui_dock_blur_y), SettingsProvider.KEY_DOCK_BLUR_Y, -120, 120, "dp"))
            if (useCoui) divider(controls)
            add(controls, slider(getString(R.string.ui_dock_blur_height), SettingsProvider.KEY_DOCK_BLUR_HEIGHT, 50, 200, "%"))
        }
        group { controls -> developerLogoColor(controls) }
        group(R.string.ui_developer_diagnostics) { controls ->
            add(controls, switchRow(getString(R.string.ui_module_logging), SettingsProvider.KEY_MODULE_LOGGING,
                getString(R.string.ui_module_logging_hint)))
        }
        group(R.string.ui_developer_rendering) { controls ->
            if(!christmas){
                val edgeHighlight=switchRow(getString(R.string.ui_kyant_highlight),SettingsProvider.KEY_AUTO_EDGE_HIGHLIGHT,
                    getString(R.string.ui_auto_edge_highlight_hint))
                gate(edgeHighlight){number(AutoIconStyle.ENGINE)==1}
                add(controls,edgeHighlight)
            }
            val options = listOf(
                Triple(R.string.ui_gpu_effects, SettingsProvider.KEY_GPU_EFFECTS, R.string.ui_gpu_effects_hint),
                Triple(R.string.ui_legacy_glass_edge, SettingsProvider.KEY_LEGACY_GLASS_EDGE, R.string.ui_legacy_glass_edge_hint),
                Triple(R.string.ui_smooth_swipe_lead, SettingsProvider.KEY_SMOOTH_SWIPE_LEAD, R.string.ui_smooth_swipe_lead_hint),
                Triple(R.string.ui_disable_edge_optimization, SettingsProvider.KEY_DISABLE_EDGE_OPTIMIZATION, R.string.ui_disable_edge_optimization_hint),
                Triple(R.string.ui_optimize_mini_icons, SettingsProvider.KEY_OPTIMIZE_MINI_ICONS, R.string.ui_optimize_mini_icons_hint),
                Triple(R.string.ui_color_only_small_folder_icons, SettingsProvider.KEY_COLOR_ONLY_SMALL_FOLDER_ICONS,
                    R.string.ui_color_only_small_folder_icons_hint),
                Triple(R.string.ui_optimize_folder_rendering, SettingsProvider.KEY_OPTIMIZE_FOLDER_RENDERING,
                    R.string.ui_optimize_folder_rendering_hint),
                Triple(R.string.ui_limit_closing_blur, SettingsProvider.KEY_LIMIT_CLOSING_BLUR, R.string.ui_limit_closing_blur_hint),
                Triple(R.string.ui_scene_drag_backdrop, SettingsProvider.KEY_SCENE_DRAG_BACKDROP, R.string.ui_scene_drag_backdrop_hint)
            )
            options.forEach { (label, key, hint) ->
                if(controls.childCount>0)divider(controls)
                add(controls, switchRow(getString(label), key, getString(hint)))
            }
        }
        group { artworkIcons(it) }
        developerOptions.visibility=if(bool(SettingsProvider.KEY_DEVELOPER_MODE))View.VISIBLE else View.GONE
        refreshers.add {developerOptions.visibility=if(bool(SettingsProvider.KEY_DEVELOPER_MODE))View.VISIBLE else View.GONE}
        gate(developerOptions){bool(SettingsProvider.KEY_DEVELOPER_MODE)}
        if (useCoui) {
            add(body, card(developer, contentInset = CouiGeometry.GROUP_INSET_DP), bottom = 12)
            add(body, developerOptions)
        } else {
            add(developer, developerOptions)
            add(body, card(developer), bottom = 12)
        }
    }
    private fun updateFluxWarning() {
        val visible = ::prefs.isInitialized && prefs.getInt(SettingsProvider.KEY_NATIVE_FLUX_SUPPORT,0)==2
        kbeDashboard.fluxWarning=visible
        val card = fluxWarning ?: return
        card.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible || !overviewResumed || navigation.current != SettingsScreen.HOME || !ValueAnimator.areAnimatorsEnabled()) {
            stopFluxPulse()
            return
        }
        if (fluxPulse != null) return
        fluxPulse = ValueAnimator.ofArgb(fluxWarningRed, Color.rgb(143, 13, 26)).apply {
            duration = 1500L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { card.setCardBackgroundColor(it.animatedValue as Int) }
            start()
        }
    }

    private fun stopFluxPulse() {
        fluxPulse?.cancel()
        fluxPulse = null
        fluxWarning?.setCardBackgroundColor(fluxWarningRed)
    }
    private fun stopModuleBlink(){
        moduleBlink?.cancel();moduleBlink=null
        moduleBlinkTarget?.alpha=1f;moduleBlinkTarget=null
    }
    private fun updateModuleBlink(blink:Boolean){
        val target=moduleToggle?.let {if(it is SquareAction)it.glyph else it}
        if(!blink || target==null){stopModuleBlink();return}
        if(moduleBlinkTarget===target && moduleBlink!=null)return
        stopModuleBlink();moduleBlinkTarget=target
        moduleBlink=ValueAnimator.ofFloat(1f,.25f,1f).apply {
            duration=1300L;repeatCount=ValueAnimator.INFINITE
            addUpdateListener {target.alpha=it.animatedValue as Float}
            start()
        }
    }
    private fun updateStatus() {
        updateFluxWarning()
        val lspActive=scopeState?.enabled ?: isModuleActive()
        val missing=lspActive && scopeState?.launcherSelected==false
        val unverified=lspActive && scopeState==null
        val active=lspActive && !missing && master()
        val ready=scopeState?.let {it.enabled && it.launcherSelected}==true
        val prompt=ready && !master()
        updateModuleBlink(prompt && overviewResumed && navigation.current==SettingsScreen.APP)
        lsposedText?.text=if(lspActive)getString(R.string.ui_lsposed_enabled) else getString(R.string.ui_lsposed_disabled)
        statusText?.text=if(active)getString(R.string.ui_cherrypick_enabled) else getString(R.string.ui_cherrypick_disabled)
        val dot=when {
            missing || unverified -> Color.rgb(145,145,145)
            active -> Color.rgb(52,193,113)
            else -> Color.rgb(232,84,84)
        }
        kbeDashboard.moduleEnabled=master()
        kbeDashboard.lsposedConnected=lspActive
        kbeDashboard.status=getString(if(active)R.string.ui_cherrypick_enabled else R.string.ui_cherrypick_disabled)
        kbeDashboard.statusColor=dot
        kbeDashboard.statusHint=when {
            missing -> getString(R.string.ui_scope_missing)
            unverified -> getString(R.string.ui_scope_unknown)
            prompt -> getString(R.string.ui_enable_module_hint)
            else -> null
        }
        statusDot?.backgroundTintList=ColorStateList.valueOf(dot)
        statusHint?.apply {
            visibility=if(missing || unverified || prompt)View.VISIBLE else View.GONE
            text=if(missing)getString(R.string.ui_scope_missing) else if(unverified)getString(R.string.ui_scope_unknown)
                else getString(R.string.ui_enable_module_hint)
        }
        statusText?.contentDescription="${lsposedText?.text}. ${statusText?.text}. ${statusHint?.text.takeIf { missing || unverified || prompt } ?: ""}"
    }
    private fun restartButton(): View =
        CouiIconButton(this, color(M.attr.colorOnPrimaryContainer), color(M.attr.colorPrimaryContainer)).apply {
            layoutParams=LinearLayout.LayoutParams(dp(64),dp(64))
            contentDescription=getString(R.string.ui_restart_launcher)
            setImageResource(R.drawable.ic_restart)
            setOnClickListener { haptic(it);restart(it) }
        }
    private fun restart(view: View?=null) {
        if(restartBusy)return
        restartBusy=true;kbeDashboard.restartBusy=true;view?.isEnabled=false
        Thread({
            val success=SuUtil.restartLauncher()
            runOnUiThread { restartBusy=false;kbeDashboard.restartBusy=false;view?.isEnabled=true
                Toast.makeText(this,if(success)getString(R.string.ui_launcher_restarted) else getString(R.string.ui_launcher_restart_error),Toast.LENGTH_SHORT).show()
            }
        },"CherryPickRestart").start()
    }
    /** Replaced by the LSPosed activation hook. */
    @Keep fun isModuleActive(): Boolean = scopeState?.let {it.enabled && it.launcherSelected} == true
}
