// Adapted from CPI-KBE-S 2.3 Screens.kt. Rows use CherryPick's routes and data.
package com.cosmod.launcherglass.ui.kbe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF as AndroidRectF
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmod.launcherglass.BuildConfig
import com.cosmod.launcherglass.R
import com.cosmod.launcherglass.ui.SettingsScreen
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.blur.MaterialBlurDefaults
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop
import io.github.suqi8.coui.kmp.effect.COUIMaterialEffect.materialPanel
import io.github.suqi8.coui.kmp.effect.LocalMaterialBackdrop
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.layout.DialogDefaults
import io.github.suqi8.coui.kmp.menu.OverlayIconDropdownMenu
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.squircle.SquircleShape
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import kotlinx.coroutines.launch

internal class KbeDashboardState {
    var page by mutableIntStateOf(0)
    var shown by mutableStateOf(false)
    var resumed by mutableStateOf(false)
    var lsposedConnected by mutableStateOf(false)
    var status by mutableStateOf("")
    var statusHint by mutableStateOf<String?>(null)
    var statusColor by mutableIntStateOf(0xff919191.toInt())
    var moduleEnabled by mutableStateOf(true)
    var fluxWarning by mutableStateOf(false)
    var reportBusy by mutableStateOf(false)
    var restartBusy by mutableStateOf(false)
    var onBack: (() -> Boolean)? = null
}

private val dockMargin = 10.dp
private val tabMotion = tween<Float>(290, easing = FastOutSlowInEasing)

private data class Feature(val screen: SettingsScreen, val title: Int, val hint: Int, val icon: Int)
private val mainFeatures = listOf(
    Feature(SettingsScreen.ICON_STUDIO, R.string.ui_group_icons, R.string.ui_tile_icons_detail, R.drawable.ic_section_icons),
    Feature(SettingsScreen.WORKSPACE, R.string.ui_group_workspace, R.string.ui_tile_desktop_detail, R.drawable.ic_section_desktop),
    Feature(SettingsScreen.PERSONALIZATION, R.string.ui_group_personalization, R.string.ui_tile_appearance_detail, R.drawable.ic_module_image),
    Feature(SettingsScreen.BEHAVIOR, R.string.ui_group_misc, R.string.ui_tile_other_detail, R.drawable.ic_section_controls),
)
private val allFeatures = mainFeatures + listOf(
    Feature(SettingsScreen.APP_ICONS, R.string.ui_desktop_app_icons, R.string.ui_desktop_app_icons_hint, R.drawable.ic_module_app_icons),
    Feature(SettingsScreen.DOCK, R.string.ui_nav_dock, R.string.ui_tile_desktop_detail, R.drawable.ic_module_dock),
    Feature(SettingsScreen.FOLDERS, R.string.ui_nav_folders, R.string.ui_tile_desktop_detail, R.drawable.ic_module_folder),
    Feature(SettingsScreen.WIDGETS, R.string.ui_widgets, R.string.ui_tile_desktop_detail, R.drawable.ic_section_widgets),
    Feature(SettingsScreen.ANIMATIONS, R.string.ui_app_animation_title, R.string.ui_group_misc_hint, R.drawable.ic_module_motion),
)

@Composable
internal fun KbeDashboard(
    state: KbeDashboardState,
    onTab: (Int) -> Unit,
    open: (SettingsScreen, Rect?) -> Unit,
    toggleModule: (Boolean) -> Unit,
    onReport: () -> Unit,
    onRestart: () -> Unit,
    onTelegram: () -> Unit,
    onSupport: () -> Unit,
    onSource: () -> Unit,
    onMelody: () -> Unit,
    captureRow: (SettingsScreen, Rect) -> Unit,
) {
    val rootLabels = listOf(stringResource(R.string.ui_nav_home), stringResource(R.string.ui_nav_module),
        stringResource(R.string.ui_about))
    val restart = stringResource(R.string.ui_restart_launcher)
    val colors = COUITheme.colorScheme
    val bottomBackdrop = if (LocalCouiBlurEnabled.current && isRuntimeShaderSupported()) rememberLayerBackdrop() else null
    val bottomMaterial = rememberMaterialBackdropProvider(bottomBackdrop)
    val pagerState = rememberPagerState(initialPage = state.page, pageCount = { rootLabels.size })
    val chromeTouch = remember { PagerTouchLock() }
    val tabState = rememberSaveableStateHolder()
    val density = LocalDensity.current
    var dockSpace by remember { mutableStateOf(66.dp) }
    val coroutineScope = rememberCoroutineScope()
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var restartDialog by rememberSaveable { mutableStateOf(false) }

    fun search(active: Boolean) {
        searching = active
        if (!active) query = ""
    }
    fun select(index: Int) {
        if (index == pagerState.targetPage) return
        coroutineScope.launch { pagerState.animateScrollToPage(index, animationSpec = tabMotion) }
    }

    LaunchedEffect(state.shown, state.page) {
        if (state.shown && !pagerState.isScrollInProgress && pagerState.settledPage != state.page)
            pagerState.scrollToPage(state.page)
    }
    LaunchedEffect(pagerState, state.shown) {
        if (state.shown) {
            snapshotFlow { pagerState.settledPage }.collect { index -> onTab(index) }
        } else {
            search(false)
        }
    }
    val back by rememberUpdatedState {
        when {
            restartDialog -> { restartDialog = false; true }
            searching -> { search(false); true }
            pagerState.currentPage != 0 -> { select(0); true }
            else -> false
        }
    }
    DisposableEffect(state) {
        state.onBack = { back() }
        onDispose { state.onBack = null }
    }

    Scaffold(modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(colors.backgroundWithCard)) {
            val layer = if (bottomBackdrop != null)
                Modifier.layerBackdrop(bottomBackdrop, drawRecordedContent = true) else Modifier
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize().clipToBounds().then(layer),
                userScrollEnabled = state.shown && !searching && !restartDialog && !chromeTouch.locked,
                beyondViewportPageCount = rootLabels.lastIndex,
                key = { it },
            ) { index ->
                tabState.SaveableStateProvider(index) {
                    val isTweaks = index == 1
                    val searchState = rememberTopAppBarSearchState(active = isTweaks && searching)
                    val pageState = rememberLazyListState()
                    val searchListState = if (isTweaks) rememberLazyListState() else pageState
                    val showResults = isTweaks && searchState.isResultsVisible
                    val context = LocalContext.current
                    val results = if (showResults) remember(query, context) {
                        val terms = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
                        if (terms.isEmpty()) emptyList() else allFeatures.filter { feature ->
                            val text = context.getString(feature.title) + " " + context.getString(feature.hint)
                            terms.all { text.contains(it, ignoreCase = true) }
                        }
                    } else emptyList()
                    val snowVisible by remember(index) {
                        derivedStateOf { !pagerState.isScrollInProgress && pagerState.settledPage == index }
                    }
                    CompositionLocalProvider(
                        LocalSnowPageVisible provides (state.shown && snowVisible && !restartDialog),
                    ) {
                        CouiPageScaffold(
                            title = rootLabels[index],
                            modifier = Modifier.fillMaxSize().imePadding(),
                            topBarStyle = CouiTopBarStyle.SettingsHome,
                            topBarSearchState = searchState.takeIf { isTweaks },
                            topBarBottomContent = {
                                if (isTweaks) TopAppBarSearchBar(
                                    query = query,
                                    onQueryChange = { query = it },
                                    expanded = searching,
                                    onExpandedChange = ::search,
                                    cancelText = stringResource(R.string.ui_cancel),
                                    label = stringResource(R.string.ui_tweaks_search),
                                    modifier = Modifier.lockPagerOnPress(chromeTouch),
                                )
                            },
                            actions = {
                                if (index == 0) {
                                    val entry = DropdownEntry(listOf(DropdownItem(text = restart, onClick = {
                                        if (!state.restartBusy) restartDialog = true
                                    })))
                                    OverlayIconDropdownMenu(
                                        entry = entry,
                                        renderInRootScaffold = false,
                                        modifier = Modifier.lockPagerOnPress(chromeTouch).snowEdge(SnowEdge.ToolbarButton),
                                    ) { Icon(ImageVector.vectorResource(R.drawable.ic_restart), restart, tint = colors.labelTheme) }
                                }
                            },
                        ) { chrome ->
                            val bottomSpace = if (searching) 0.dp else dockSpace
                            val padding = remember(chrome.contentPadding, bottomSpace) {
                                DashboardPadding(chrome.contentPadding, bottomSpace)
                            }
                            val modifier = when {
                                !isTweaks -> Modifier
                                showResults -> Modifier.topAppBarSearchResults(searchState)
                                else -> Modifier.topAppBarSearchContent(searchState)
                            }
                            DashboardList(chrome, padding, if (showResults) searchListState else pageState, modifier) {
                                when (index) {
                                    0 -> homeItems(state, onMelody)
                                    1 -> {
                                        val features = if (showResults) results else mainFeatures
                                        if (features.isNotEmpty()) group(if (showResults) "results" else "features") {
                                            features.forEach { feature ->
                                                item(feature.screen) {
                                                    FeatureRow(feature, captureRow) { target, bounds ->
                                                        if (searching) search(false)
                                                        open(target, bounds)
                                                    }
                                                }
                                            }
                                        } else if (query.isNotBlank()) item("empty") {
                                            Text(stringResource(R.string.ui_tweaks_no_results),
                                                Modifier.padding(horizontal = 16.dp), color = colors.labelSecondary,
                                                style = COUITheme.textStyles.bodyS)
                                        }
                                    }
                                    else -> aboutItems(state, toggleModule, open, onReport, onTelegram,
                                        onSupport, onSource, captureRow)
                                }
                            }
                        }
                    }
                }
            }
            if (!searching) Box(
                Modifier.align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(bottom = dockMargin)
                    .onSizeChanged { dockSpace = with(density) { it.height.toDp() } + dockMargin },
            ) {
                CompositionLocalProvider(LocalMaterialBackdrop provides bottomMaterial) {
                    FloatingNavigationBar(
                        materialEffect = LocalCouiBlurEnabled.current,
                        defaultWindowInsetsPadding = false,
                        horizontalOutSidePadding = 12.dp,
                    ) {
                        val icons = listOf(R.drawable.ic_nav_home, R.drawable.ic_nav_module, R.drawable.ic_section_info)
                        rootLabels.forEachIndexed { index, label ->
                            FloatingNavigationBarItem(
                                selected = pagerState.targetPage == index,
                                onClick = { select(index) },
                                icon = ImageVector.vectorResource(icons[index]),
                                label = label,
                                colors = FloatingNavigationBarDefaults.itemColors(selectedColor = colors.labelTheme),
                            )
                        }
                    }
                }
            }
        }
        CompositionLocalProvider(LocalPageBackdrop provides bottomBackdrop) {
            val blur = panelBlur(MaterialBlurDefaults::dialog)
            OverlayDialog(
                show = restartDialog,
                title = restart,
                summary = stringResource(R.string.ui_tweaks_restart_confirm),
                backgroundModifier = blur?.backgroundModifier ?: Modifier,
                backgroundColor = blur?.backgroundColor ?: DialogDefaults.backgroundColor(),
                materialStroke = blur != null,
                renderInRootScaffold = true,
                outsideMargin = DpSize(
                    DialogDefaults.outsideMargin.width,
                    DialogDefaults.outsideMargin.height + dockSpace,
                ),
                onDismissRequest = { restartDialog = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(stringResource(R.string.ui_cancel), onClick = { restartDialog = false }),
                    positive = DialogButtonBarAction(restart, recommended = true, onClick = {
                        restartDialog = false
                        onRestart()
                    }),
                )
            }
        }
    }
}

@Composable
private fun DashboardList(
    chrome: CouiPageContentScope, padding: PaddingValues, state: LazyListState,
    modifier: Modifier = Modifier, content: LazyListScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxSize().then(modifier).couiPageScroll(chrome),
            state = state,
            contentPadding = padding,
            overscrollEffect = null,
            flingBehavior = rememberCOUIFlingBehavior(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

private fun LazyListScope.group(key: String, title: Int? = null, rows: CardListGroupScope.() -> Unit) {
    item(key = key, contentType = "preferences") {
        Column {
            if (title != null) SmallTitle(
                text = stringResource(title), textColor = COUITheme.colorScheme.labelSecondary,
                insideMargin = PaddingValues(start = 16.dp, top = 5.dp, bottom = 7.dp),
            )
            Card(Modifier.fillMaxWidth().snowEdge(SnowEdge.Card), cornerRadius = 22.dp,
                insideMargin = PaddingValues(0.dp)) {
                CardListGroup(content = rows)
            }
        }
    }
}

private fun LazyListScope.homeItems(state: KbeDashboardState, onMelody: () -> Unit) {
    item("banner") { Banner(onMelody) }
    group("module", R.string.ui_dashboard_status) {
        item {
            InfoRow("LSPosed",
                value = stringResource(if (state.lsposedConnected) R.string.ui_dashboard_connected else R.string.ui_dashboard_disconnected),
                summary = listOfNotNull(state.status.takeIf(String::isNotBlank), state.statusHint).joinToString("\n"),
                statusColor = Color(state.statusColor))
        }
    }
    if (state.fluxWarning) item("flux") {
        val active = state.shown && state.resumed && state.page == 0
        val amount = if (active) {
            rememberInfiniteTransition(label = "Flux warning").animateFloat(
                initialValue = 0f, targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse), label = "warning shade",
            ).value
        } else 0f
        Card(
            modifier = Modifier.fillMaxWidth().snowEdge(SnowEdge.Card),
            colors = CardDefaults.defaultColors(color = lerp(Color(0xffd32134), Color(0xff8f0d1a), amount),
                contentColor = Color.White),
            insideMargin = PaddingValues(16.dp),
        ) {
            Text(stringResource(R.string.ui_flux_only_title), color = Color.White, style = COUITheme.textStyles.headlineXS)
            Text(stringResource(R.string.ui_flux_only_warning), color = Color.White, style = COUITheme.textStyles.bodyS)
        }
    }
    group("device", R.string.ui_device) {
        item {
            val model = android.os.Build.MODEL
            val manufacturer = android.os.Build.MANUFACTURER
            val device = if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model"
            InfoRow(stringResource(R.string.ui_dashboard_model), value = device)
        }
        item { InfoRow("Android", value = "${android.os.Build.VERSION.RELEASE} · API ${android.os.Build.VERSION.SDK_INT}") }
        item { InfoRow(stringResource(R.string.ui_firmware), summary = android.os.Build.DISPLAY) }
    }
}

private fun LazyListScope.aboutItems(
    state: KbeDashboardState, toggle: (Boolean) -> Unit, open: (SettingsScreen, Rect?) -> Unit,
    report: () -> Unit, telegram: () -> Unit, support: () -> Unit, source: () -> Unit,
    capture: (SettingsScreen, Rect) -> Unit,
) {
    group("preferences") {
        item {
            SwitchPreference(title = stringResource(R.string.ui_module), checked = state.moduleEnabled,
                onCheckedChange = toggle, insideMargin = preferencePadding)
        }
        item { LinkedRow(stringResource(R.string.ui_settings), null, R.drawable.ic_settings, SettingsScreen.APP_SETTINGS, capture, open) }
    }
    group("contributors", R.string.ui_dashboard_authors) {
        item {
            LinkedRow(stringResource(R.string.ui_dashboard_contributors), null, R.drawable.ic_section_people,
                SettingsScreen.CONTRIBUTORS, capture, open)
        }
    }
    group("links") {
        item { DashboardRow("Telegram", icon = R.drawable.ic_telegram, onClick = telegram) }
        item { DashboardRow(stringResource(R.string.ui_source_code), icon = R.drawable.ic_section_code, onClick = source) }
        item {
            DashboardRow(stringResource(if (state.reportBusy) R.string.ui_report_creating else R.string.ui_logs),
                icon = R.drawable.ic_section_document, enabled = !state.reportBusy, onClick = report)
        }
    }
    group("version", R.string.ui_dashboard_version_info) {
        item { InfoRow(stringResource(R.string.ui_version), value = BuildConfig.VERSION_NAME) }
        item { InfoRow(stringResource(R.string.ui_dashboard_build), value = BuildConfig.VERSION_CODE.toString()) }
        item { DashboardRow(stringResource(R.string.ui_support_project), onClick = support) }
    }
}

@Composable
private fun Banner(onMelody: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val picture = if (LocalCouiBlurEnabled.current && isRuntimeShaderSupported()) rememberLayerBackdrop() else null
    val material = rememberMaterialBackdropProvider(picture)
    val materialColors = rememberSettingsColorScheme(dark = true)
    val interaction = remember { MutableInteractionSource() }
    val label = stringResource(R.string.ui_tweaks_banner_melody)
    val tilePx = with(density) { 40.dp.roundToPx().coerceAtLeast(48) }
    val tileBitmap: ImageBitmap = remember(context, tilePx) {
        val raw = BitmapFactory.decodeResource(context.resources, R.drawable.ic_launcher_artwork)
        val scaled = Bitmap.createScaledBitmap(raw, tilePx, tilePx, true)
        if (scaled !== raw) raw.recycle()
        val out = Bitmap.createBitmap(tilePx, tilePx, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(out)
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG)
        val r = tilePx * 0.25f
        val path = AndroidPath().apply {
            addRoundRect(AndroidRectF(0f, 0f, tilePx.toFloat(), tilePx.toFloat()), r, r, AndroidPath.Direction.CW)
        }
        canvas.drawPath(path, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        if (scaled !== out) scaled.recycle()
        out.asImageBitmap()
    }
    val scrollTransition = rememberInfiniteTransition(label = "banner_icon_lines")
    val scrollProgress by scrollTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "banner_icon_scroll",
    )
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(min = 164.dp).snowEdge(SnowEdge.Card).clip(SquircleShape(28.dp))
            .combinedClickable(onClick = {}, onLongClick = onMelody,
                onLongClickLabel = label, hapticFeedbackEnabled = false),
    ) {
        val iconSize = (maxWidth * .29f).coerceIn(64.dp, 104.dp)
        val layer = if (picture != null)
            Modifier.layerBackdrop(picture, drawRecordedContent = true) else Modifier
        Box(Modifier.matchParentSize().then(layer).drawWithCache {
            val rtl = layoutDirection == LayoutDirection.Rtl
            val glowCenter = Offset(size.width * if (rtl) .2f else .8f, size.height * .5f)
            val base = Brush.linearGradient(
                listOf(Color(0xff25131e), Color(0xff652441), Color(0xff461a30)),
                start = Offset(if (rtl) size.width else 0f, size.height),
                end = Offset(if (rtl) 0f else size.width, 0f),
            )
            val glow = Brush.radialGradient(
                listOf(Color(0x88e27b9d), Color.Transparent), glowCenter, size.height * .85f,
            )
            val scrim = Brush.horizontalGradient(
                if (rtl) listOf(Color.Transparent, Color(0x4425131e), Color(0x9925131e))
                else listOf(Color(0x9925131e), Color(0x4425131e), Color.Transparent),
            )
            val iconPx = 40.dp.roundToPx()
            val stepPx = 54.dp.toPx()
            val diag = kotlin.math.hypot(size.width.toDouble(), size.height.toDouble()).toFloat()
            val halfSpan = diag * 0.7f
            val rowCount = kotlin.math.ceil(halfSpan / stepPx).toInt() + 1
            val stepInt = kotlin.math.round(stepPx).toInt().coerceAtLeast(1)
            val boxCenter = Offset(size.width * 0.5f, size.height * 0.5f)
            val startColX = (boxCenter.x - halfSpan).toInt() - stepInt
            val endColX = (boxCenter.x + halfSpan).toInt() + stepInt
            onDrawBehind {
                drawRect(base)
                drawRect(glow)
                rotate(degrees = 65f, pivot = center) {
                    for (row in -rowCount..rowCount) {
                        val y = (center.y + row * stepPx - iconPx * 0.5f).toInt()
                        val dir = if (row % 2 == 0) 1f else -1f
                        val shift = ((scrollProgress * dir + 1f) % 1f) * stepInt
                        translate(left = shift, top = 0f) {
                            var colX = startColX
                            while (colX <= endColX) {
                                drawImage(
                                    image = tileBitmap,
                                    dstOffset = IntOffset(colX, y),
                                    dstSize = IntSize(iconPx, iconPx),
                                    alpha = 0.16f,
                                )
                                colX += stepInt
                            }
                        }
                    }
                }
                drawRect(scrim)
            }
        })
        Row(
            Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CherryPick", Modifier.semantics { heading() }, color = Color.White,
                    fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
                COUITheme(colors = materialColors) {
                    CompositionLocalProvider(LocalMaterialBackdrop provides material) {
                        Box(
                            Modifier.defaultMinSize(minWidth = 54.dp, minHeight = 34.dp)
                                .then(
                                    if (material != null) Modifier.materialPanel(interaction, cornerRadius = 50.dp,
                                        enabled = true, motionEnabled = false)
                                    else Modifier.background(Color(0x38ffffff), CircleShape)
                                )
                                .padding(horizontal = 13.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("v${BuildConfig.VERSION_NAME}", color = Color.White,
                                fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            Image(painterResource(R.drawable.ic_launcher_artwork), null,
                Modifier.size(iconSize).clip(SquircleShape(iconSize / 4)))
        }
    }
}

@Composable
private fun InfoRow(title: String, value: String? = null, summary: String? = null, statusColor: Color? = null) {
    BasicComponent(title = title, summary = summary, insideMargin = preferencePadding,
        modifier = Modifier.heightIn(min = 54.dp), endActions = {
            if (statusColor != null) Box(Modifier.padding(end = 7.dp).size(8.dp).background(statusColor, CircleShape))
            if (value != null) Text(value, color = COUITheme.colorScheme.labelSecondary,
                fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        })
}

private val preferencePadding = PaddingValues(horizontal = 16.dp, vertical = 13.dp)
private val iconRowPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

@Composable
private fun DashboardRow(
    title: String, summary: String? = null, icon: Int? = null, enabled: Boolean = true,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    ArrowPreference(title = title, summary = summary, enabled = enabled,
        startAction = icon?.let(::glyph), modifier = modifier.heightIn(min = 54.dp),
        insideMargin = if (icon == null) preferencePadding else iconRowPadding, onClick = onClick)
}

@Composable
private fun FeatureRow(feature: Feature, capture: (SettingsScreen, Rect) -> Unit, open: (SettingsScreen, Rect?) -> Unit) {
    LinkedRow(stringResource(feature.title), stringResource(feature.hint), feature.icon, feature.screen, capture, open)
}

@Composable
private fun LinkedRow(
    title: String, summary: String?, icon: Int, screen: SettingsScreen,
    capture: (SettingsScreen, Rect) -> Unit, open: (SettingsScreen, Rect?) -> Unit,
) {
    val location = remember { arrayOfNulls<Rect>(1) }
    DashboardRow(title = title, summary = summary, icon = icon,
        modifier = Modifier.onGloballyPositioned {
            val bounds = it.boundsInWindow()
            location[0] = bounds
            if (bounds.width > 0f && bounds.height > 0f) capture(screen, bounds)
        },
        onClick = { open(screen, location[0]) })
}

private fun glyph(icon: Int): @Composable () -> Unit = {
    Icon(ImageVector.vectorResource(icon), null, Modifier.size(23.dp), tint = COUITheme.colorScheme.labelTheme)
}

private class DashboardPadding(private val page: PaddingValues, private val dockSpace: Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = page.calculateLeftPadding(layoutDirection) + 16.dp
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = page.calculateRightPadding(layoutDirection) + 16.dp
    override fun calculateTopPadding(): Dp = page.calculateTopPadding()
    override fun calculateBottomPadding(): Dp = page.calculateBottomPadding() + dockSpace + 18.dp
}
