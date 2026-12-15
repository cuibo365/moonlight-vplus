package com.limelight.home

import android.app.Activity
import android.net.VpnService
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import com.easytier.jni.EasyTierVpnService
import com.limelight.R
import com.limelight.preferences.CrownTheme
import com.limelight.ui.ThemedComponentActivity
import com.limelight.utils.easytier.EasyTierTunnelMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Launcher entry of the app: a sign-in screen when this device has no network identity yet, and
 * the bottom-navigation shell afterwards.
 *
 * This replaced [com.limelight.PcView] as the home screen entry (manifest: this activity owns the
 * MAIN/LAUNCHER filters). PcView is still declared and exported because the activity aliases, the
 * shortcut trampoline and Settings' "back to PC list" resolve to it, but it is no longer reachable
 * from the launcher.
 *
 * "Signed in" here only means the network values are stored and valid; there is no server to
 * authenticate against. Two behaviours matter for the tunnel:
 *
 *  - **resume**: entering this screen while already signed in brings the mesh back up, so the app
 *    does not need to be re-configured after every restart;
 *  - **switch**: signing out stops the running instance *before* returning to the form — otherwise
 *    the next "connect" would be ignored, because the service refuses to start twice.
 */
class HomeShellActivity : ThemedComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // The launch theme is @style/Theme.App.Starting (same splash PcView used). Installing it
        // before super.onCreate hands the window over to postSplashScreenTheme = AppTheme; without
        // this call the activity would stay on the splash theme and never show the content.
        val splash = installSplashScreen()
        val contentReady = AtomicBoolean(false)
        // Compose commits its first frame asynchronously, so the icon is held until the composition
        // is in — but never past the cap, otherwise a slow start would look like a freeze.
        val splashDeadline = SystemClock.uptimeMillis() + 800L
        splash.setKeepOnScreenCondition {
            !contentReady.get() && SystemClock.uptimeMillis() < splashDeadline
        }

        super.onCreate(savedInstanceState)

        // Android 15 enforces edge-to-edge for targetSdk 35, and older releases only get it when
        // asked; doing it explicitly keeps one behaviour everywhere. Compose then applies the
        // status bar inset to the content and the bottom bar keeps its own navigation inset, so
        // the gesture pill never covers the tabs.
        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            CrownTheme {
                SystemBarAppearance()

                // First composition is in: let the splash fade out over the real UI.
                LaunchedEffect(Unit) { contentReady.set(true) }

                val context = this@HomeShellActivity
                val scope = rememberCoroutineScope()
                var signedIn by rememberSaveable {
                    mutableStateOf(LoginSession.isSignedIn(context))
                }
                // Null until something has been saved: the form then starts blank instead of
                // showing the shipped template. After a sign-out it holds the network that is
                // still configured, so signing back in is one tap rather than five fields.
                var draft by remember { mutableStateOf(LoginSession.savedDraft(context)) }
                var busy by remember { mutableStateOf(false) }
                var signingOut by remember { mutableStateOf(false) }

                // Moonlight's host database and pairing stack; only bound while the shell is shown.
                val hostClient = remember { HostClient(this@HomeShellActivity) }
                DisposableEffect(hostClient) {
                    hostClient.bind()
                    onDispose { hostClient.unbind() }
                }

                val vpnConsent = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    busy = false
                    if (result.resultCode == Activity.RESULT_OK) {
                        startTunnel(context)
                    } else {
                        Toast.makeText(context, R.string.home_login_vpn_denied, Toast.LENGTH_LONG)
                            .show()
                    }
                }

                // TUN mode asks for VpnService consent first; no-TUN mode starts straight away.
                val launchTunnel: () -> Unit = {
                    val consent = if (EasyTierTunnelMode.isTunEnabled(context)) {
                        VpnService.prepare(context)
                    } else {
                        null
                    }
                    if (consent == null) {
                        startTunnel(context)
                    } else {
                        vpnConsent.launch(consent)
                    }
                }

                // Resume the network on entry. Runs once per process start (a rotation re-runs it,
                // but by then the instance is already requested and this returns immediately).
                LaunchedEffect(Unit) {
                    if (!signedIn || EasyTierVpnService.isRequested) {
                        return@LaunchedEffect
                    }
                    launchTunnel()
                }

                val submit: (LoginDraft) -> Unit = { submitted ->
                    busy = true
                    scope.launch {
                        if (!LoginSession.signIn(context, submitted)) {
                            busy = false
                            Toast.makeText(context, R.string.home_login_save_failed, Toast.LENGTH_LONG)
                                .show()
                            return@launch
                        }
                        // Editing the network while an instance is running would be silently
                        // ignored, because the service refuses a second start. Tear it down first.
                        if (EasyTierVpnService.isRequested) {
                            withContext(Dispatchers.IO) { EasyTierVpnService.stop() }
                        }
                        signedIn = true
                        draft = submitted
                        val consent = if (submitted.tunMode) VpnService.prepare(context) else null
                        if (consent == null) {
                            busy = false
                            startTunnel(context)
                        } else {
                            vpnConsent.launch(consent)
                        }
                    }
                }

                // Signing out is the "switch network" path: stop the mesh off the main thread, keep
                // the values in the TOML (only the session flag is cleared) and then show the form
                // again, pre-filled with what was running.
                val signOut: () -> Unit = {
                    if (!signingOut) {
                        signingOut = true
                        scope.launch {
                            withContext(Dispatchers.IO) { EasyTierVpnService.stop() }
                            LoginSession.signOut(context)
                            draft = LoginSession.savedDraft(context)
                            signedIn = false
                            signingOut = false
                        }
                    }
                }

                if (signedIn) {
                    HomeShellScreen(
                        hostClient = hostClient,
                        signingOut = signingOut,
                        onSignOut = signOut
                    )
                } else {
                    LoginScreen(
                        busy = busy,
                        onSubmit = submit,
                        prefill = draft ?: LoginDraft()
                    )
                }
            }
        }
    }
}

/**
 * Starts the EasyTier instance through the shared service. Callers must already hold VpnService
 * consent when TUN mode is selected (or the service will refuse without the dialog).
 */
private fun startTunnel(activity: Activity) {
    EasyTierVpnService.requestStart(activity)
}
