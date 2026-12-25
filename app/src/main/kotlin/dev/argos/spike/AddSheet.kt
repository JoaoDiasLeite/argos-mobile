package dev.argos.spike

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** The paper clip of a message box: files, a photo taken now, what is said aloud, and the texts kept for reuse. */
@Composable
fun AddButton(onFiles: (List<Uri>) -> Unit, onText: (String) -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    // Kept as text: the camera may take the app's place in memory while it is open.
    var photo by rememberSaveable { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { if (it.isNotEmpty()) onFiles(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val at = photo?.let(Uri::parse) ?: return@rememberLauncherForActivityResult
        photo = null
        // Its place in the gallery was made before the photo: without one it goes again.
        if (taken) onFiles(listOf(at)) else runCatching { context.contentResolver.delete(at, null, null) }
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onText)
        }
    }
    fun attempt(what: () -> Unit) {
        open = false
        try {
            what()
        } catch (_: Exception) {
            Toast.makeText(context, R.string.add_none, Toast.LENGTH_LONG).show()
        }
    }

    IconBtn(Icons.Clip, stringResource(R.string.key_attach)) { open = true }
    if (open) {
        Sheet(stringResource(R.string.key_attach), onDismiss = { open = false }) {
            MenuRow(stringResource(R.string.add_files)) { attempt { picker.launch("*/*") } }
            MenuRow(stringResource(R.string.add_photo)) {
                attempt {
                    val at = place(context)
                    photo = at.toString()
                    camera.launch(at)
                }
            }
            MenuRow(stringResource(R.string.add_voice)) {
                attempt {
                    voice.launch(
                        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM),
                    )
                }
            }
            MenuRow(stringResource(R.string.add_saved)) {
                open = false
                saved = true
            }
        }
    }
    if (saved) SavedReplies(onDismiss = { saved = false }) {
        saved = false
        onText(it)
    }
}

private fun place(ctx: Context): Uri {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "argos-${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Argos")
    }
    return ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IllegalStateException()
}

/** The same list the terminal's panel has: a text kept there is at hand here too. */
@Composable
private fun SavedReplies(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val context = LocalContext.current
    remember { Snippets.load(context) }
    var adding by remember { mutableStateOf(false) }
    Sheet(stringResource(R.string.add_saved), onDismiss = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Snippets.list.forEach { snippet -> MenuRow(snippet.text.lineSequence().first().take(60)) { onPick(snippet.text) } }
            if (Snippets.list.isEmpty()) Helper(stringResource(R.string.add_saved_none), Modifier.padding(horizontal = 16.dp))
            SheetLink(stringResource(R.string.add_saved_new)) { adding = true }
        }
    }
    if (adding) {
        RenameSheet(stringResource(R.string.add_saved_new), "", onDismiss = { adding = false }) {
            Snippets.save(context, null, it)
            adding = false
        }
    }
}
