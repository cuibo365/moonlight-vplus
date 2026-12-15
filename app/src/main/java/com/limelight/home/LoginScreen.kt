package com.limelight.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.limelight.R
import com.limelight.utils.easytier.defaultDeviceName

/**
 * Sign-in screen for the reworked shell, following the easy-remote desktop client: one card with
 * the four values that define a direct EasyTier network (rendezvous node, network name, network
 * secret, virtual IP) and a single action.
 *
 * Everything is local — there is no account to authenticate against — so this screen never talks
 * to a server. It validates the shape of the values, hands them to [onSubmit] and leaves the
 * persistence + tunnel start to the host activity.
 *
 * The shipped template values (`10.0.0.1/24`, `easytier`, `tcp://public.easytier.top:11010`) are
 * never shown as if they were the user's own: on a fresh install the caller passes nothing
 * ([prefill] defaults to an empty [LoginDraft]); after signing out it passes the network that is
 * still stored, so getting back in is one tap.
 *
 * An empty device name is not an error: the real device name is substituted on submit, exactly
 * like the desktop client treats a blank hostname.
 *
 * The values are still remembered per field so a rotation or a trip through the VPN consent dialog
 * does not wipe what the user typed.
 */
@Composable
internal fun LoginScreen(
    busy: Boolean,
    onSubmit: (LoginDraft) -> Unit,
    prefill: LoginDraft = LoginDraft(),
) {
    var deviceName by rememberSaveable { mutableStateOf(prefill.deviceName) }
    var node by rememberSaveable { mutableStateOf(prefill.node) }
    var networkName by rememberSaveable { mutableStateOf(prefill.networkName) }
    var networkSecret by rememberSaveable { mutableStateOf(prefill.networkSecret) }
    var virtualIp by rememberSaveable { mutableStateOf(prefill.virtualIp) }
    var tunMode by rememberSaveable { mutableStateOf(prefill.tunMode) }
    var secretVisible by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val submit: () -> Unit = {
        focusManager.clearFocus()
        // Blank device name means "use this device's own name", the same rule as the desktop
        // client. Resolving it here (and writing it back into the field) means the stored TOML
        // never carries an empty hostname and the user sees what will be announced.
        val effectiveName = deviceName.trim().ifEmpty { defaultDeviceName(context) }
        if (deviceName != effectiveName) {
            deviceName = effectiveName
        }
        val draft = LoginDraft(effectiveName, node, networkName, networkSecret, virtualIp, tunMode = tunMode).normalized()
        val failure = draft.validate()
        if (failure != null) {
            error = failure.messageRes
        } else {
            error = null
            onSubmit(draft)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(40.dp))

        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_home_devices),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
        }

        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.home_login_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.home_login_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(24.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 20.dp)
            ) {
                LoginField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = stringResource(R.string.home_login_field_device),
                    supporting = stringResource(R.string.home_login_field_device_hint),
                    placeholder = stringResource(R.string.home_login_field_device_placeholder),
                    keyboardType = KeyboardType.Text,
                    enabled = !busy,
                    onDone = submit
                )

                Spacer(Modifier.height(12.dp))
                LoginField(
                    value = node,
                    onValueChange = { node = it },
                    label = stringResource(R.string.home_login_field_node),
                    supporting = stringResource(R.string.home_login_field_node_hint),
                    placeholder = stringResource(R.string.home_login_field_node_placeholder),
                    keyboardType = KeyboardType.Uri,
                    enabled = !busy,
                    onDone = submit
                )

                Spacer(Modifier.height(12.dp))
                LoginField(
                    value = networkName,
                    onValueChange = { networkName = it },
                    label = stringResource(R.string.home_login_field_name),
                    supporting = stringResource(R.string.home_login_field_name_hint),
                    keyboardType = KeyboardType.Text,
                    enabled = !busy,
                    onDone = submit
                )

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = networkSecret,
                    onValueChange = { networkSecret = it },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    label = { Text(stringResource(R.string.home_login_field_secret)) },
                    supportingText = {
                        Text(stringResource(R.string.home_login_field_secret_hint))
                    },
                    visualTransformation = if (secretVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        TextButton(
                            onClick = { secretVisible = !secretVisible },
                            enabled = !busy
                        ) {
                            Text(
                                text = stringResource(
                                    if (secretVisible) {
                                        R.string.home_login_password_hide
                                    } else {
                                        R.string.home_login_password_show
                                    }
                                ),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() })
                )

                Spacer(Modifier.height(12.dp))
                LoginField(
                    value = virtualIp,
                    onValueChange = { virtualIp = it },
                    label = stringResource(R.string.home_login_field_ip),
                    supporting = stringResource(R.string.home_login_field_ip_hint),
                    placeholder = stringResource(R.string.home_login_field_ip_placeholder),
                    keyboardType = KeyboardType.Text,
                    enabled = !busy,
                    onDone = submit
                )

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.home_login_field_tun_mode),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.home_login_field_tun_mode_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = tunMode,
                        onCheckedChange = { tunMode = it },
                        enabled = !busy
                    )
                }

                val failure = error
                if (failure != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(failure),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = submit,
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.home_login_action_connecting))
                    } else {
                        Text(stringResource(R.string.home_login_action_connect))
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.home_login_footer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun LoginField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    supporting: String,
    keyboardType: KeyboardType,
    enabled: Boolean,
    onDone: () -> Unit,
    placeholder: String? = null,
) {
    // Declared explicitly: a composable lambda cannot be inferred inside an if-expression.
    val placeholderContent: (@Composable () -> Unit)? = if (placeholder == null) {
        null
    } else {
        { Text(placeholder, style = MaterialTheme.typography.bodyMedium) }
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        label = { Text(label) },
        placeholder = placeholderContent,
        supportingText = { Text(supporting) },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = ImeAction.Next
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() })
    )
}
