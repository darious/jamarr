package com.jamarr.tv.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.R
import com.jamarr.tv.presentation.SignInUi
import com.jamarr.tv.presentation.SignInViewModel
import com.jamarr.tv.ui.components.PillButton
import com.jamarr.tv.ui.components.TvTextField
import com.jamarr.tv.ui.components.requestFocusWhenReady
import com.jamarr.tv.ui.theme.Inter
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JShapes
import kotlinx.coroutines.delay

/**
 * Sign-in, full screen: the server's address, then a code to approve from a phone or computer that is already
 * signed in (or the QR code, which opens /activate with the code filled in). A password form is the fallback.
 */
@Composable
fun SignInScreen() {
    val c = LocalContainer.current
    val vm = viewModel { SignInViewModel(c) }
    val ui by vm.state.collectAsStateWithLifecycle()
    Box(
        Modifier.fillMaxSize().background(
            Brush.radialGradient(listOf(JColors.Accent.copy(alpha = 0.16f), Color.Transparent), center = Offset(380f, 220f), radius = 900f),
        ),
    ) {
        Column(Modifier.padding(start = 100.dp, top = 54.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.jamarr_logo), null, Modifier.size(48.dp))
                Text("Sign in to Jamarr", style = J.type.hero, color = JColors.Text, modifier = Modifier.padding(start = 11.dp))
            }
            when (val s = ui) {
                is SignInUi.Server -> ServerStep(s, vm::connect)
                is SignInUi.Code -> CodeStep(s, vm::changeServer, vm::usePassword)
                is SignInUi.Password -> PasswordStep(s, vm::signInWithPassword, vm::useCode, vm::changeServer)
            }
        }
    }
}

@Composable
private fun ServerStep(s: SignInUi.Server, onConnect: (String) -> Unit) {
    var url by rememberSaveable(s.url) { mutableStateOf(s.url) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocusWhenReady() }
    Column(Modifier.padding(top = 36.dp).width(470.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Your Jamarr server's address", style = J.type.rowTitle, color = JColors.Muted)
        TvTextField(
            url, { url = it }, "https://music.example.com", Modifier.fillMaxWidth(), label = "Server address", height = 34.dp,
            imeAction = ImeAction.Go, keyboardType = KeyboardType.Uri, requester = field, onDone = onConnect,
        )
        if (s.error != null) Text(s.error, style = J.type.body, color = JColors.Down)
        PillButton(if (s.busy) "Connecting…" else "Continue", null, { if (!s.busy) onConnect(url) }, primary = true)
    }
}

@Composable
private fun CodeStep(s: SignInUi.Code, onChangeServer: () -> Unit, onPassword: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.expiresAtMs) { while (true) { now = System.currentTimeMillis(); delay(1_000L) } }
    val left = ((s.expiresAtMs - now) / 1000).coerceAtLeast(0)
    val firstButton = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstButton.requestFocusWhenReady() }
    Row(Modifier.padding(top = 30.dp)) {
        Column(Modifier.width(470.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Step("1", "On your phone or computer, go to") {
                Text(s.activateUrl.removePrefix("https://").removePrefix("http://"), style = J.type.screenTitle.copy(fontSize = 18.sp), color = JColors.AccentText)
            }
            Step("2", "Enter this code") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = "Code ${s.userCode}" }) {
                    s.userCode.forEach { ch ->
                        if (ch == '-') Box(Modifier.size(12.dp, 2.5.dp).clip(JShapes.Pill).background(JColors.Subtle))
                        else Box(
                            Modifier.size(46.dp, 58.dp).clip(RoundedCornerShape(7.dp)).background(JColors.Chip),
                            contentAlignment = Alignment.Center,
                        ) { Text(ch.toString(), fontFamily = Inter, fontSize = 30.sp, color = JColors.Text, textAlign = TextAlign.Center) }
                    }
                }
            }
            Step("3", "Approve the TV there. It signs in by itself; nothing to type here.") {}
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(JShapes.Round).background(if (s.denied) JColors.Down else JColors.Accent))
                Text(
                    if (s.denied) "Denied on the web. Getting a new code…" else "Waiting for approval · the code expires in %d:%02d".format(left / 60, left % 60),
                    style = J.type.body, color = JColors.Muted, modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Column(Modifier.padding(start = 70.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            QrCode(s.qrUrl, Modifier.size(210.dp))
            Text("Or scan with your phone's camera", style = J.type.body, color = JColors.Muted, modifier = Modifier.padding(top = 10.dp))
        }
    }
    Row(Modifier.padding(top = 34.dp).width(790.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Server: ${s.server.removePrefix("https://").removePrefix("http://")}", style = J.type.body, color = JColors.Subtle, modifier = Modifier.weight(1f))
        PillButton("Change server", null, onChangeServer, modifier = Modifier.focusRequester(firstButton))
        PillButton("Use a password instead", null, onPassword)
    }
}

@Composable
private fun Step(n: String, text: String, content: @Composable () -> Unit) {
    Row {
        Box(Modifier.size(20.dp).clip(JShapes.Round).background(JColors.Accent.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
            Text(n, style = J.type.button, color = JColors.AccentText)
        }
        Column(Modifier.padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text, style = J.type.rowTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = JColors.Muted)
            content()
        }
    }
}

@Composable
private fun PasswordStep(s: SignInUi.Password, onSignIn: (String, String) -> Unit, onUseCode: () -> Unit, onChangeServer: () -> Unit) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocusWhenReady() }
    Column(Modifier.padding(top = 30.dp).width(420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (s.codeless) "This server doesn't offer sign-in by code yet. Sign in with your username and password."
            else "Sign in with your Jamarr username and password",
            style = J.type.rowTitle, color = JColors.Muted,
        )
        TvTextField(user, { user = it }, "Username or email", Modifier.fillMaxWidth(), height = 32.dp, imeAction = ImeAction.Next, requester = field)
        TvTextField(pass, { pass = it }, "Password", Modifier.fillMaxWidth(), height = 32.dp, password = true, imeAction = ImeAction.Done, onDone = { onSignIn(user, pass) })
        if (s.error != null) Text(s.error, style = J.type.body, color = JColors.Down)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (s.busy) "Signing in…" else "Sign in", null, { if (!s.busy) onSignIn(user, pass) }, primary = true)
            if (!s.codeless) PillButton("Use a code instead", null, onUseCode)
            PillButton("Change server", null, onChangeServer)
        }
    }
}

/** A QR code on a white tile. */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { encodeQr(text) }
    Canvas(modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(14.dp).semantics { contentDescription = "QR code: $text" }) {
        if (matrix == null) return@Canvas
        val cell = size.minDimension / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) drawRect(JColors.Bg, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

private fun encodeQr(text: String): BitMatrix? = runCatching {
    QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
}.getOrNull()
