package com.andrerinas.openheadunit.main

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.Verdict
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipSearch
import com.andrerinas.openheadunit.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The wizard's MFi chip search. A ViewModel, so a recreated activity keeps the search and its result. */
class OnboardingChipSearchViewModel : ViewModel() {
    data class State(val searching: Boolean = false, val verdict: Verdict? = null)

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private var stepShown = false

    /** Searches once each time the CarPlay step comes into view. */
    fun onStep(context: Context, shown: Boolean) {
        if (shown && !stepShown) search(context, userAsked = false)
        stepShown = shown
    }

    /** A chip found by a tap turns native CarPlay on, as a good import does. */
    fun search(context: Context, userAsked: Boolean) {
        if (!MfiChipLocationPolicy.searchOffered(Build.VERSION.SDK_INT) || mutableState.value.searching) return
        val appContext = context.applicationContext
        val last = mutableState.value.verdict
        mutableState.value = State(searching = true, verdict = last)
        viewModelScope.launch {
            var verdict: Verdict? = null
            try {
                verdict = withContext(Dispatchers.IO) { MfiChipSearch.run(appContext, userAsked) }
                if (userAsked && verdict is Verdict.Found) App.provide(appContext).settings.carPlayNativeEnabled = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("CarPlayNative: the MFi chip search failed", e)
            } finally {
                mutableState.value = State(searching = false, verdict = verdict ?: last)
            }
        }
    }
}
