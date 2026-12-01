package com.muthukumar.graqanvas

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.firestore.FirebaseFirestore
import com.muthukumar.graqanvas.canvas.CanvasActions
import com.muthukumar.graqanvas.canvas.CanvasScreen
import com.muthukumar.graqanvas.canvas.CanvasViewModel
import com.muthukumar.graqanvas.canvas.Exporter
import com.muthukumar.graqanvas.data.AuthRepository
import com.muthukumar.graqanvas.data.CanvasRepository
import com.muthukumar.graqanvas.design.Cairn
import com.muthukumar.graqanvas.design.CairnTheme
import com.muthukumar.graqanvas.domain.Export
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val auth by lazy { AuthRepository() }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            CairnTheme {
                val user by auth.user.collectAsState(initial = auth.currentUser)
                val motion = Cairn.motion
                AnimatedContent(
                    targetState = user?.uid,
                    transitionSpec = { (fadeIn(motion.base()) + scaleIn(motion.settle(), initialScale = 0.98f)) togetherWith fadeOut(motion.exit()) },
                    label = "root",
                ) { uid ->
                    if (uid == null) AuthScreen(auth) else SignedIn(uid)
                }
            }
        }
    }

    @Composable
    private fun SignedIn(uid: String) {
        val vm: CanvasViewModel = viewModel(key = uid) { CanvasViewModel(CanvasRepository(FirebaseFirestore.getInstance(), uid)) }
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val colors = Cairn.colors
        val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                val text = withContext(Dispatchers.IO) { runCatching { contentResolver.openInputStream(uri)?.bufferedReader()?.readText() }.getOrNull() }
                if (text == null) vm.showToast("Couldn't read that file") else vm.importJson(text)
            }
        }
        // Voice capture goes through the system speech recogniser: no microphone permission needed here.
        val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { vm.dump(it.replaceFirstChar(Char::uppercase)) }
            }
        }
        val actions = remember(vm, colors) {
            object : CanvasActions {
                override fun exportImage() {
                    val graph = vm.scene // the level you're looking at
                    if (graph.cards.isEmpty()) return
                    vm.showToast("Drawing image…")
                    scope.launch {
                        val file = withContext(Dispatchers.Default) { Exporter.renderPng(context, graph, vm::cardSize, colors, vm.hubId) }
                        Exporter.share(context, file, "image/png", "Share canvas image")
                    }
                }
                override fun exportPdf() {
                    val graph = vm.scene
                    if (graph.cards.isEmpty()) return
                    vm.showToast("Drawing PDF…")
                    scope.launch {
                        val file = withContext(Dispatchers.Default) { Exporter.renderPdf(context, graph, vm::cardSize, colors, vm.hubId) }
                        Exporter.share(context, file, "application/pdf", "Share canvas PDF")
                    }
                }
                override fun exportJson() {
                    val file = Exporter.writeText(context, "canvas-${LocalDate.now()}.json", Export.toJson(vm.graph))
                    Exporter.share(context, file, "application/json", "Save backup")
                }
                override fun exportMermaid() = Exporter.shareText(context, Export.toMermaid(vm.scene), "Share as Mermaid")
                override fun shareOutline(markdown: String) = Exporter.shareText(context, markdown, "Share outline")
                override fun voiceDump() {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say one thought")
                    try { speech.launch(intent) } catch (_: ActivityNotFoundException) { vm.showToast("No speech recogniser on this phone") }
                }
                override fun importJson() = importer.launch(arrayOf("application/json", "text/plain", "*/*"))
                override fun signOut() {
                    vm.commitEdit()
                    auth.signOut()
                    viewModelStore.clear() // the old VM's listeners die on sign-out; never reuse it
                }
            }
        }
        Box(Modifier.fillMaxSize()) { CanvasScreen(vm, actions) }
    }
}
