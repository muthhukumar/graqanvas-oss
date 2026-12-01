package com.muthukumar.graqanvas

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.muthukumar.graqanvas.data.AuthRepository
import com.muthukumar.graqanvas.design.ButtonKind
import com.muthukumar.graqanvas.design.Cairn
import com.muthukumar.graqanvas.design.CairnButton
import com.muthukumar.graqanvas.design.CairnGlyph
import com.muthukumar.graqanvas.design.CairnTextField
import com.muthukumar.graqanvas.design.drawTopo
import kotlinx.coroutines.launch

/** The one screen before the canvas: sign in (or create the account) once. */
@Composable
fun AuthScreen(auth: AuthRepository) {
    val c = Cairn.colors
    val motion = Cairn.motion
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var create by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (busy) return
        if (email.isBlank() || password.isEmpty()) { error = "Enter your email and password."; return }
        busy = true; error = null
        scope.launch { error = auth.submit(email, password, create); busy = false }
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Canvas(Modifier.fillMaxSize()) {
            drawTopo(c.topo, Rect(0f, 0f, size.width / density, size.height / density), 1f, density) { x, y -> Offset(x * density, y * density) }
        }
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Column(Modifier.widthIn(max = 380.dp).fillMaxWidth()) {
                CairnGlyph(size = 56.dp)
                Spacer(Modifier.height(20.dp))
                Text("Canvas", style = Cairn.type.display, color = c.ink)
                Spacer(Modifier.height(6.dp))
                AnimatedContent(create, transitionSpec = { fadeIn(motion.quick()) togetherWith fadeOut(motion.exit()) }, label = "sub") {
                    Text(if (it) "Make an account. Your canvas syncs to it." else "One canvas, everywhere you sign in.", style = Cairn.type.body, color = c.ink3)
                }
                Spacer(Modifier.height(28.dp))
                CairnTextField(email, { email = it }, label = "Email", placeholder = "you@example.com", keyboardType = KeyboardType.Email)
                Spacer(Modifier.height(14.dp))
                CairnTextField(password, { password = it }, label = "Password", placeholder = if (create) "At least 6 characters" else "",
                    password = true, imeAction = ImeAction.Done, onIme = ::submit, error = error)
                Spacer(Modifier.height(22.dp))
                CairnButton(if (create) "Create account" else "Sign in", ::submit, Modifier.fillMaxWidth(), kind = ButtonKind.Primary, loading = busy)
                Spacer(Modifier.height(8.dp))
                CairnButton(if (create) "I have an account" else "Create an account", { create = !create; error = null }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
            }
        }
    }
}
