package org.zotero.android.screens.root

import android.content.Intent
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import org.zotero.android.architecture.BaseViewModel2
import org.zotero.android.architecture.ViewEffect
import org.zotero.android.architecture.ViewState
import org.zotero.android.screens.dashboard.deeplink.ZoteroDeepLinkParser
import org.zotero.android.screens.share.ShareRawAttachmentLoader
import org.zotero.android.sync.SessionController
import javax.inject.Inject

@HiltViewModel
class RootViewModel @Inject constructor(
    private val sessionController: SessionController,
    private val shareRawAttachmentLoader: ShareRawAttachmentLoader
    ) : BaseViewModel2<RootViewState, RootViewEffect>(initialState = RootViewState()) {

    fun init(intent: Intent) = viewModelScope.launch {
        val deepLink = intent.dataString?.takeIf { ZoteroDeepLinkParser.isZoteroLink(it) }
        if (!sessionController.isLoggedIn) {
            triggerEffect(RootViewEffect.NavigateToSignIn)
        } else if (deepLink != null) {
            // Checked before sharing: the share loader treats any intent data as a shared file.
            triggerEffect(RootViewEffect.NavigateToDashboardWithLink(deepLink))
        } else if (shareRawAttachmentLoader.maybeLoadFromIntent(intent)) {
            triggerEffect(RootViewEffect.NavigateToShare)
        } else {
            triggerEffect(RootViewEffect.NavigateToDashboard)
        }
    }
}

class RootViewState : ViewState

sealed class RootViewEffect : ViewEffect {
    object NavigateToSignIn : RootViewEffect()
    object NavigateToDashboard : RootViewEffect()
    object NavigateToShare : RootViewEffect()
    data class NavigateToDashboardWithLink(val link: String) : RootViewEffect()
}
