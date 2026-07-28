package dev.jellyfinwear.ui.components

import android.app.RemoteInput
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.wear.input.RemoteInputIntentHelper

private const val RESULT_KEY = "watch_text_input"

/**
 * Text entry via the Wear system input picker, which offers keyboard, voice and canned
 * replies. Preferred over dropping a raw IME on a 1-inch screen.
 *
 * Returns a launcher: call it with a label to prompt, and [onText] fires with the result.
 * Cancelling produces no callback.
 *
 * Note the picker does not mask input, so a password is briefly visible while typing —
 * unavoidable on Wear, and the reason we persist only the resulting token.
 */
@Composable
fun rememberTextInput(onText: (String) -> Unit): (String) -> Unit {
  val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val data: Intent = result.data ?: return@rememberLauncherForActivityResult
    RemoteInput.getResultsFromIntent(data)
      ?.getCharSequence(RESULT_KEY)
      ?.toString()
      ?.let(onText)
  }
  return remember(launcher) {
    { label: String ->
      val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
      val inputs = listOf(RemoteInput.Builder(RESULT_KEY).setLabel(label).build())
      RemoteInputIntentHelper.putRemoteInputsExtra(intent, inputs)
      launcher.launch(intent)
    }
  }
}
