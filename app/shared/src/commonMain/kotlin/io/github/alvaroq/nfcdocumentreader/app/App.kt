package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alvaroq.nfcdocumentreader.CheckStatus
import io.github.alvaroq.nfcdocumentreader.ReadError

/**
 * The one screen of the app, as an itinerary: the key, the document, the
 * stations of the read, and a result page where each check lands as a stamp.
 * Everything read stays on this screen, in memory.
 */
@Composable
fun App(controller: ReaderController, camera: MrzCamera? = null, demoMode: Boolean = false, autoDemo: DemoEnding? = null) {
    val state by controller.state.collectAsState()
    var form by remember { mutableStateOf(KeyForm()) }
    var tab by remember { mutableStateOf(KeyTab.NUMBER_AND_DATES) }
    var details by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    // An automatic demo (launch argument, debuggable builds only): the specimen key, a pause on the key screen, a read.
    if (demoMode && autoDemo != null) {
        LaunchedEffect(autoDemo) {
            controller.beginDemoSession()
            form = DEMO_KEY_FORM
            delay(AUTO_DEMO_KEY_SCREEN_MILLIS)
            controller.playDemo(autoDemo)
        }
    }
    val read = { focus.clearFocus(); controller.readOrCancel(form.forTab(tab)) }

    StampsTheme {
        Surface(Modifier.fillMaxSize(), color = LocalInk.current.app) {
            if (scanning && camera != null) {
                ScanScreen(
                    camera = camera,
                    onKey = { key ->
                        form = form.withScannedKey(key, currentYear())
                        tab = KeyTab.NUMBER_AND_DATES
                        scanning = false
                    },
                    onClose = { scanning = false },
                )
                return@Surface
            }
            val screen = when {
                state.busy -> Screen.READING
                state.view != null -> Screen.RESULT
                state.failure.let { it != null && it.kind() != FailureKind.CANCELLED } -> Screen.FAILURE
                else -> Screen.KEY
            }
            AnimatedContent(
                screen,
                transitionSpec = { (fadeIn(tween(260, delayMillis = 80)) + slideInVertically(tween(320)) { it / 12 }) togetherWith fadeOut(tween(120)) },
                label = "screen",
            ) { shown ->
                when (shown) {
                    Screen.KEY -> KeyScreen(
                        controller, state, form, tab, camera != null, demoMode,
                        onForm = { form = it },
                        onTab = { tab = it },
                        onScan = { focus.clearFocus(); scanning = true },
                        onRead = read,
                    )
                    Screen.READING -> ReadingScreen(state, onCancel = read)
                    Screen.RESULT -> state.view?.let { view ->
                        if (details) {
                            DetailsScreen(view, onBack = { details = false })
                        } else {
                            ResultScreen(view, onAgain = { details = false; controller.dismiss() }, onDetails = { details = true })
                        }
                    }
                    Screen.FAILURE -> state.failure?.let { error ->
                        FailureScreen(
                            error, state,
                            onReadAgain = read,
                            onBack = controller::dismiss,
                            onScan = if (camera != null) ({ controller.dismiss(); scanning = true }) else null,
                        )
                    }
                }
            }
        }
    }
}

private enum class Screen { KEY, READING, RESULT, FAILURE }

/** How long an automatic demo stays on the filled key screen before the read starts. */
const val AUTO_DEMO_KEY_SCREEN_MILLIS: Long = 2_500

/** The common frame: safe area, padding, the eyebrow and the route. */
@Composable
private fun Page(
    eyebrow: String,
    station: Station,
    stalled: Boolean = false,
    scroll: Boolean = true,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val focus = LocalFocusManager.current
    // A tap anywhere outside a field hides the keyboard.
    Column(
        Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { focus.clearFocus() } }
            .safeDrawingPadding().padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        val body = Modifier.weight(1f).fillMaxWidth()
        Column(
            if (scroll) body.verticalScroll(rememberScrollState()) else body,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Eyebrow(eyebrow)
            RouteBar(station, stalled = stalled)
            content()
        }
        // Pinned under the content: the main action is always on screen.
        if (bottom != null) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = bottom)
        }
    }
}

@Composable
private fun PaperCard(modifier: Modifier = Modifier, tint: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val ink = LocalInk.current
    Column(
        modifier.fillMaxWidth().shadow(3.dp, RoundedCornerShape(14.dp), ambientColor = ink.ink, spotColor = ink.ink)
            .clip(RoundedCornerShape(14.dp)).background(tint ?: ink.paper)
            .border(1.dp, ink.cardEdge, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val ink = LocalInk.current
    Button(
        onClick, modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled, shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ink.button, contentColor = ink.onButton),
    ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val ink = LocalInk.current
    OutlinedButton(
        onClick, modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, ink.text),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = ink.text),
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

// ---------------------------------------------------------------- key

@Composable
private fun KeyScreen(
    controller: ReaderController,
    state: ReaderState,
    form: KeyForm,
    tab: KeyTab,
    hasCamera: Boolean,
    demoMode: Boolean,
    onForm: (KeyForm) -> Unit,
    onTab: (KeyTab) -> Unit,
    onScan: () -> Unit,
    onRead: () -> Unit,
) {
    val ink = LocalInk.current
    val focus = LocalFocusManager.current
    Page("Station 1 of 6 · Key", Station.KEY, bottom = { PrimaryButton("Read", onRead) }) {
        var demoMenu by remember { mutableStateOf(false) }
        Box {
            // Demo mode (debuggable builds only): a long press on the title plays a scripted read with the specimen.
            Text(
                "Enter the key", style = MaterialTheme.typography.titleMedium, color = ink.text,
                modifier = Modifier.semantics { heading() }.then(
                    if (demoMode) Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { focus.clearFocus(); demoMenu = true }) } else Modifier,
                ),
            )
            if (demoMode) {
                androidx.compose.material3.DropdownMenu(demoMenu, onDismissRequest = { demoMenu = false }) {
                    DemoEnding.entries.forEach { ending ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Demo: ${ending.label}") },
                            onClick = { demoMenu = false; controller.playDemo(ending) },
                        )
                    }
                }
            }
        }
        // The camera is the easy way: it comes first, filled, in the accent colour.
        PaperCard {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, ink.ink, RoundedCornerShape(10.dp)).selectableGroup(),
            ) {
                KeyTab.entries.forEach { t ->
                    val selected = t == tab
                    Box(
                        Modifier.weight(1f).background(if (selected) ink.ink else Color.Transparent)
                            .selectable(selected, role = Role.Tab, onClick = { focus.clearFocus(); onTab(t) }).padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(t.label, color = if (selected) ink.paper else ink.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
            if (tab == KeyTab.NUMBER_AND_DATES) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KeyField(
                        "Document number", form.number, KeyboardType.Text, KeyboardCapitalization.Characters,
                        modifier = Modifier.weight(1f), placeholder = "L898902C3",
                    ) { onForm(form.copy(number = it)) }
                    // The camera fills the number and both dates: its button shows a data page in a viewfinder.
                    if (hasCamera) ScanButton(onScan)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KeyField("Date of birth", form.birthDate, KeyboardType.Text, modifier = Modifier.weight(1f), placeholder = "dd/MM/yyyy") {
                        onForm(form.copy(birthDate = it))
                    }
                    KeyField("Date of expiry", form.expiryDate, KeyboardType.Text, modifier = Modifier.weight(1f), placeholder = "dd/MM/yyyy", imeAction = ImeAction.Done) {
                        onForm(form.copy(expiryDate = it))
                    }
                }
            } else {
                KeyField("Card access number", form.can, KeyboardType.Number, placeholder = "6 digits", imeAction = ImeAction.Done) { onForm(form.copy(can = it)) }
            }
            if (state.status == KEY_HINT) Notice(KEY_HINT, ink.fail, ink.failBg)
            if (state.failure == ReadError.Cancelled) Notice("Cancelled. Nothing was read.", ink.na, ink.paper2)
        }
        ReadingMode(controller, state)
        state.status.takeIf { it.isNotEmpty() && it != KEY_HINT && state.failure == null }?.let {
            Text(it, fontFamily = Mono, fontSize = 11.sp, color = ink.textMute)
        }
    }
}

/** The camera entry: a data page inside a viewfinder, on gold. The number and dates fill in by themselves. */
@Composable
private fun ScanButton(onScan: () -> Unit) {
    val ink = LocalInk.current
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).background(ink.gold)
            .clickable(onClickLabel = "Scan the data page with the camera", role = Role.Button, onClick = onScan)
            .padding(horizontal = 6.dp, vertical = 5.dp),
    ) { DataPageInViewfinder(Modifier.width(66.dp).height(46.dp)) }
}

@Composable
private fun DataPageInViewfinder(modifier: Modifier) {
    val ink = LocalInk.current
    // A scan line sweeps down the page and back, and the viewfinder corners breathe: it reads as "scanning".
    val loop = rememberInfiniteTransition(label = "scan")
    val sweep by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sweep")
    val breathe by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "breathe")
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val m = size.height * 0.11f
        val px = androidx.compose.ui.geometry.Offset(m, m)
        val page = androidx.compose.ui.geometry.Size(w - 2 * m, h - 2 * m)
        drawRoundRect(ink.paper, px, page, androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
        // Photo box and printed lines.
        drawRoundRect(ink.paper2, androidx.compose.ui.geometry.Offset(m + 6.dp.toPx(), m + 6.dp.toPx()), androidx.compose.ui.geometry.Size(page.width * 0.24f, page.height * 0.48f), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
        val lx = m + page.width * 0.36f
        listOf(0.16f, 0.3f, 0.44f).forEach { y ->
            drawLine(ink.rule, androidx.compose.ui.geometry.Offset(lx, m + page.height * y), androidx.compose.ui.geometry.Offset(w - m - 6.dp.toPx(), m + page.height * y), 2.dp.toPx())
        }
        // The two machine-readable lines, as chevron-like ticks.
        listOf(0.72f, 0.86f).forEach { y ->
            var x = m + 6.dp.toPx()
            while (x < w - m - 8.dp.toPx()) {
                drawLine(ink.ink, androidx.compose.ui.geometry.Offset(x, m + page.height * y), androidx.compose.ui.geometry.Offset(x + 3.dp.toPx(), m + page.height * y), 1.6.dp.toPx())
                x += 5.dp.toPx()
            }
        }
        // The scan line, with a soft glow, inside the page.
        val ly = m + page.height * (0.08f + 0.84f * sweep)
        drawRect(ink.gold.copy(alpha = 0.25f), androidx.compose.ui.geometry.Offset(m, ly - 3.dp.toPx()), androidx.compose.ui.geometry.Size(page.width, 6.dp.toPx()))
        drawLine(ink.fail.copy(alpha = 0.85f), androidx.compose.ui.geometry.Offset(m + 2.dp.toPx(), ly), androidx.compose.ui.geometry.Offset(w - m - 2.dp.toPx(), ly), 1.5.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        // Viewfinder corners, pulled in a little on each breath.
        val c = size.height * 0.2f
        val sw = 2.dp.toPx()
        val inset = 2.dp.toPx() * breathe
        listOf(inset to inset, w - inset to inset, inset to h - inset, w - inset to h - inset).forEach { (x, y) ->
            val dx = if (x < w / 2) c else -c
            val dy = if (y < h / 2) c else -c
            drawLine(ink.onGold, androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Offset(x + dx, y), sw, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(ink.onGold, androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Offset(x, y + dy), sw, androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

@Composable
private fun Notice(text: String, fg: Color, bg: Color) {
    Text(text, color = fg, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(bg).padding(10.dp))
}

/** The expert setting: every mode visible at once, as a segmented control like the key tabs. */
@Composable
private fun ReadingMode(controller: ReaderController, state: ReaderState) {
    val ink = LocalInk.current
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Eyebrow("Reading mode")
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, ink.cardEdge, RoundedCornerShape(10.dp))
                .selectableGroup(),
        ) {
            controller.choices.forEach { choice ->
                val selected = choice.id == state.choice.id
                Box(
                    Modifier.weight(1f).background(if (selected) ink.text else Color.Transparent)
                        .selectable(selected, enabled = !state.busy, role = Role.RadioButton, onClick = { focus.clearFocus(); controller.select(choice) })
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        choice.label, fontFamily = Mono, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, softWrap = false,
                        color = if (selected) ink.app else ink.text,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
        controller.choicesNote?.let { Text(it, fontSize = 11.sp, lineHeight = 14.sp, color = ink.textMute, modifier = Modifier.padding(top = 2.dp)) }
    }
}

@Composable
private fun KeyField(
    label: String,
    value: String,
    type: KeyboardType,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    modifier: Modifier = Modifier.fillMaxWidth(),
    placeholder: String? = null,
    imeAction: ImeAction = ImeAction.Next,
    onChange: (String) -> Unit,
) {
    val ink = LocalInk.current
    val focus = LocalFocusManager.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // A field of a paper form: small caps label, typed value in monospace on an ink rule.
    Column(modifier) {
        Eyebrow(label, colour = if (focused) ink.ink else ink.inkMute)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            interactionSource = interaction,
            textStyle = TextStyle(fontFamily = Mono, fontSize = 17.sp, color = ink.ink, letterSpacing = 1.sp),
            cursorBrush = SolidColor(ink.ink),
            // No suggestions: the key must not reach a keyboard dictionary.
            keyboardOptions = KeyboardOptions(
                capitalization = capitalization, autoCorrectEnabled = false, keyboardType = type, imeAction = imeAction,
            ),
            // Next moves to the following field; Done on the last one hides the keyboard.
            keyboardActions = KeyboardActions(
                onNext = { focus.moveFocus(FocusDirection.Next) },
                onDone = { focus.clearFocus() },
            ),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            decorationBox = { inner ->
                Column(Modifier.padding(top = 6.dp)) {
                    Box {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                placeholder, fontFamily = Mono, fontSize = 13.sp, color = ink.inkMute.copy(alpha = 0.4f),
                                modifier = Modifier.align(Alignment.CenterStart),
                            )
                        }
                        inner()
                    }
                    Box(
                        Modifier.padding(top = 6.dp).fillMaxWidth().height(if (focused) 2.dp else 1.dp)
                            .background(if (focused) ink.ink else ink.rule),
                    )
                }
            },
        )
    }
}

// ---------------------------------------------------------------- reading

@Composable
private fun ReadingScreen(state: ReaderState, onCancel: () -> Unit) {
    val ink = LocalInk.current
    val station = state.station ?: Station.DOCUMENT
    // Content stays in the upper part: on iOS the system sheet covers the lower part during a read.
    Page("Station ${station.ordinal + 1} of 6 · ${station.label}", station, scroll = false, bottom = { SecondaryButton("Cancel", onCancel) }) {
        PaperCard {
            AnimatedContent(
                station,
                // Along the route: the next station slides in from the right as the previous one leaves to the left.
                transitionSpec = {
                    (slideInHorizontally(tween(320)) { it / 2 } + fadeIn(tween(240, delayMillis = 60))) togetherWith
                        (slideOutHorizontally(tween(260)) { -it / 2 } + fadeOut(tween(160)))
                },
                label = "station",
            ) { shown ->
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StationGlyph(shown, Modifier.size(104.dp).scale(pulse(shown == Station.DOCUMENT)))
                    Text(stationTitle(shown), style = MaterialTheme.typography.headlineLarge, color = ink.ink, modifier = Modifier.semantics { heading() })
                    Text(stationHint(shown), color = ink.inkMute, fontSize = 15.sp)
                }
            }
            Perforation()
            // The live steps: the latest four, each ticked as it arrives.
            Column(Modifier.heightIn(min = 88.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (state.liveSteps.isEmpty()) {
                    Text("Waiting for the document", color = ink.inkMute, fontSize = 13.sp)
                }
                state.liveSteps.takeLast(4).forEach { step ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusGlyph(CheckStatus.PASSED, ink.pass, Modifier.size(14.dp))
                        Text(step, color = ink.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- result

@Composable
private fun ResultScreen(view: ReadView, onAgain: () -> Unit, onDetails: () -> Unit) {
    val ink = LocalInk.current
    val report = view.report
    val verdict = report.verdict()
    val tint = when (verdict) {
        Verdict.AUTHENTIC -> ink.passBg
        Verdict.PARTIAL -> ink.paper
        Verdict.VERIFICATION_FAILED -> ink.failBg
    }
    Page(
        "Result · ${view.access.substringAfter(": ")} · ${view.millis} ms", Station.VERIFY,
        bottom = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Details", onDetails, Modifier.weight(1f))
                PrimaryButton("Read another", onAgain, Modifier.weight(1f))
            }
        },
    ) {
        PaperCard(tint = tint) {
            if (verdict == Verdict.VERIFICATION_FAILED) Eyebrow("Strongest warning", colour = ink.fail)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                VerdictMark(verdict, delayMillis = 4 * STAMP_STAGGER + 150)
                Column(Modifier.weight(1f)) {
                    Text(
                        verdictHeadline(report), style = MaterialTheme.typography.headlineSmall,
                        color = if (verdict == Verdict.VERIFICATION_FAILED) ink.fail else ink.ink,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(verdictSummary(report), color = ink.inkMute, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2)
                }
            }
            Perforation()
            val stamps = report.stamps()
            stamps.chunked(2).forEachIndexed { row, pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEachIndexed { col, stamp ->
                        InkStamp(stamp, delayMillis = (row * 2 + col) * STAMP_STAGGER + 100, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        HolderCard(view)
    }
}

private const val STAMP_STAGGER = 160

@Composable
private fun HolderCard(view: ReadView) {
    val ink = LocalInk.current
    PaperCard {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val shape = RoundedCornerShape(8.dp)
            val photo = view.photo
            if (photo != null) {
                Image(photo, "Face image read from the document", Modifier.width(84.dp).height(108.dp).clip(shape), contentScale = ContentScale.Crop)
            } else {
                Silhouette(Modifier.width(84.dp).height(108.dp).clip(shape))
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Eyebrow("Holder", colour = ink.inkMute)
                view.holder.forEachIndexed { i, line ->
                    Text(
                        line, color = ink.ink,
                        fontFamily = if (i == 0) Serif else Mono,
                        fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal,
                        fontSize = if (i == 0) 17.sp else 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailsScreen(view: ReadView, onBack: () -> Unit) {
    val ink = LocalInk.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "‹  Details", style = MaterialTheme.typography.headlineSmall, color = ink.text,
            modifier = Modifier.semantics { heading() }.clip(RoundedCornerShape(8.dp))
                .clickable(onClickLabel = "Back to the result", onClick = onBack).padding(vertical = 6.dp, horizontal = 4.dp),
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DetailsBody(view)
        }
    }
}

@Composable
private fun DetailsBody(view: ReadView) {
    val ink = LocalInk.current
    PaperCard {
        view.report.stamps().zip(view.checks).forEach { (stamp, line) ->
            Row(verticalAlignment = Alignment.Top) {
                StatusGlyph(stamp.status, ink.ink, Modifier.padding(top = 3.dp).size(14.dp))
                Column(Modifier.padding(start = 8.dp)) {
                    Text(stamp.title, color = ink.ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(line.text, color = ink.inkMute, fontFamily = Mono, fontSize = 12.sp)
                }
            }
        }
        Perforation()
        view.authenticity.forEach { Text(it, color = ink.ink, fontSize = 13.sp) }
        Text(view.access, color = ink.ink, fontSize = 13.sp)
        Perforation()
        Eyebrow("For the tested-documents table (no holder data)", colour = ink.inkMute)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(view.testedDocumentsLine, color = ink.ink, fontFamily = Mono, fontSize = 11.sp)
                if (view.steps.isNotEmpty()) {
                    Eyebrow("Diagnostic steps (no holder data)", colour = ink.inkMute)
                    Text(view.steps.joinToString("\n"), color = ink.ink, fontFamily = Mono, fontSize = 11.sp)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- failure

@Composable
private fun FailureScreen(error: ReadError, state: ReaderState, onReadAgain: () -> Unit, onBack: () -> Unit, onScan: (() -> Unit)?) {
    val ink = LocalInk.current
    val kind = error.kind()
    // Where the read stopped: before the chip opened for a key problem, at the document otherwise.
    val stoppedAt = when (kind) {
        FailureKind.CHECK_KEY -> Station.OPEN
        else -> Station.DOCUMENT
    }
    Page("No result · ${errorName(error)}", stoppedAt, stalled = true) {
        PaperCard(tint = if (kind == FailureKind.CHECK_KEY) ink.warnBg else ink.paper) {
            Text(failureTitle(error), style = MaterialTheme.typography.headlineSmall, color = ink.ink, modifier = Modifier.semantics { heading() })
            Text(failureMessage(error), color = ink.inkMute, fontSize = 15.sp)
            if (state.liveSteps.isNotEmpty()) {
                Perforation()
                Text("Reached: ${state.liveSteps.last()}", color = ink.inkMute, fontFamily = Mono, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.weight(1f, fill = false))
        when (kind) {
            // Wrong keys can lock a chip: no quick retry, back to the key first.
            FailureKind.CHECK_KEY -> {
                PrimaryButton("Check the key", onBack)
                onScan?.let { SecondaryButton("Scan the document again", it) }
            }
            FailureKind.TRY_AGAIN -> {
                PrimaryButton("Read again", onReadAgain)
                SecondaryButton("Back to the key", onBack)
            }
            FailureKind.DEVICE, FailureKind.DOCUMENT, FailureKind.CANCELLED -> PrimaryButton("Back to the key", onBack)
        }
    }
}

private fun errorName(error: ReadError): String = when (error) {
    is ReadError.Unexpected -> "Unexpected"
    else -> error.toString()
}
