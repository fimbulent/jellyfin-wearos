package dev.jellyfinwear.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import dev.jellyfinwear.ui.components.rememberTextInput

@Composable
private fun FormColumn(content: @Composable () -> Unit) {
  ScreenScaffold {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 32.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
  }
}

@Composable
private fun ErrorText(message: String?) {
  if (message != null) {
    Text(
      text = message,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.error,
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

@Composable
fun ServerScreen(
  state: SetupState,
  onServerInput: (String) -> Unit,
  onConnect: () -> Unit,
) {
  val promptForText = rememberTextInput(onServerInput)
  FormColumn {
    Text(
      text = "Connect to Jellyfin",
      textAlign = TextAlign.Center,
      style = MaterialTheme.typography.titleMedium,
    )
    Text(
      text = "Server address",
      textAlign = TextAlign.Center,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(
      onClick = { promptForText("Server address") },
      modifier = Modifier.fillMaxWidth(),
      label = {
        Text(
          text = state.serverInput.ifBlank { "jellyfin.example.net" },
          maxLines = 2,
        )
      },
    )
    ErrorText(state.error)
    if (state.busy) {
      CircularProgressIndicator()
    } else {
      Button(
        onClick = onConnect,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Connect") },
      )
    }
  }
}

@Composable
fun LoginScreen(
  state: SetupState,
  onUsername: (String) -> Unit,
  onPassword: (String) -> Unit,
  onSignIn: () -> Unit,
) {
  val promptForUsername = rememberTextInput(onUsername)
  val promptForPassword = rememberTextInput(onPassword)
  FormColumn {
    Text(
      text = state.serverName.ifBlank { "Sign in" },
      textAlign = TextAlign.Center,
      style = MaterialTheme.typography.titleMedium,
    )
    Button(
      onClick = { promptForUsername("Username") },
      modifier = Modifier.fillMaxWidth(),
      label = { Text(state.username.ifBlank { "Username" }) },
    )
    Button(
      onClick = { promptForPassword("Password") },
      modifier = Modifier.fillMaxWidth(),
      // Never render the password back to the screen.
      label = { Text(if (state.password.isBlank()) "Password" else "••••••") },
    )
    ErrorText(state.error)
    if (state.busy) {
      CircularProgressIndicator()
    } else {
      Button(
        onClick = onSignIn,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Sign in") },
      )
    }
  }
}
