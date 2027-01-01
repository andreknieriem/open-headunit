package com.andrerinas.openheadunit.connection.carkey.fyt

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.carkey.CarKeyReceiver
import com.andrerinas.openheadunit.connection.carkey.ProjectionFront
import com.andrerinas.openheadunit.input.MediaKeyReclaimPolicy
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.SUExecutor
import com.andrerinas.openheadunit.utils.SystemProperties
import java.util.concurrent.ConcurrentLinkedQueue

private const val MODULE_BT = 2
private const val CODE_APP_ID = 0
private const val CODE_MCU_ON = 1
private const val CODE_ACC_ON = 50
private const val CODE_CALL_STATE = 9

// based of decompilation of "com.syu.steer_HD.apk"
// this mainly adds support for uis7870 (dudu 7, tested)
// although this should also affect all other uis models (uis7862 ...)
class CarFYTReceiver : CarKeyReceiver {

    private var connection: IPCConnection? = null

    override val isSupported: Boolean get() {
        return SystemProperties.exists("ro.fyt.platform") ||
            SystemProperties.exists("syu.fyt.platform")
    }

    override val isSUNeeded = true
    override val isSessionScoped = true

    override fun register(context: Context) {
        AppLog.i("CarKeyReceiver: Detected FYT device!")

        val suExecutor = App.provide(context).suExecutor
        this.connection = IPCConnection(context, suExecutor, this)
        connection!!.connect()

        // ask for root early
        Handler(Looper.getMainLooper()).post {
            suExecutor.checkPermissionOnBoot()
        }
    }

    override fun unregister() {
        connection?.disconnect()
        connection = null
    }

    override fun onProjectionFront(front: ProjectionFront?) {
        connection?.hold?.onFront(front)
    }

    override fun onReclaimRan() {
        connection?.hold?.onReclaimRan()
    }


    // reference: com.syu.ipcself.Conn, com.syu.steer.ipc.Ipc_NewNotifyPage
    private class IPCConnection(
        val context: Context,
        val suExecutor: SUExecutor,
        val receiver: CarFYTReceiver) : ServiceConnection {

        private val PACKAGE_NAME = "com.syu.ms"
        private val CLASS_NAME = "app.ToolkitService"

        private var handler: Handler? = null
        private var toolkit: RemoteToolkit? = null
        // The unit keeps a listener until this process ends, so each one is taken back at session end.
        private val registrations = ConcurrentLinkedQueue<Registration>()
        @Volatile private var closed = false
        @Volatile private var mainModule: RemoteModule? = null
        @Volatile var hold: FytAppIdHold? = null
            private set

        fun connect() {
            if (this.handler != null)
                return

            // create separate thread
            val thread = HandlerThread("ConnectionThread")
            thread.start()

            handler = Handler(thread.looper)
            hold = FytAppIdHold(
                handler!!,
                readAppId = { SystemProperties.get(MediaKeyReclaimPolicy.APP_ID_PROPERTY)?.toIntOrNull() },
                send = { mainModule?.cmd(0, intArrayOf(FytAppIdHoldPolicy.OUR_ID)) },
            )

            // initiate on new thread
            handler!!.post(this::attemptConnect)
        }

        private fun attemptConnect() {
            if (this.handler == null || this.toolkit != null)
                return;

            val intent = Intent()
            intent.setClassName(PACKAGE_NAME, CLASS_NAME)

            if (!context.bindService(intent, this, Context.BIND_AUTO_CREATE))
                handler!!.postDelayed(this::attemptConnect, 2000)
        }

        fun disconnect() {
            if (this.handler == null)
                return

            /*if (this.module != null) {
                // stop receiving updates
                module!!.cmd(2, ints = intArrayOf(0))
                //module!!.cmd(4)
            }*/

            this.handler!!.removeCallbacksAndMessages(null)
            this.handler!!.looper.quit()
            closed = true
            dropRegistrations()
            try {
                context.unbindService(this)
            } catch (e: IllegalArgumentException) {
                // Ignore if not registered/bound
            }
            this.handler = null
            this.toolkit = null
            this.mainModule = null
            suExecutor.setProp("sys.carlink.type", "0") // removes key focus from app
        }

        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            AppLog.i("CarKeyReceiver: Connected with FYT Service")

            val toolkit = RemoteToolkit.Stub.asInterface(binder)
            this.toolkit = toolkit

            if (!observe(toolkit, 0, intArrayOf(133))) {
                AppLog.w("CarKeyReceiver: Failed to bind into module 0. Not observing keys")
                return
            }

            // obtain key focus
            suExecutor.setProp("sys.carlink.type", "2")

            handler?.post { registerHold(toolkit) }
        }

        /** Runs on the connection thread. A dead com.syu.ms must not end our process. */
        private fun registerHold(toolkit: RemoteToolkit) {
            hold?.onConnected()
            try {
                // Flag 1 sends the present value at once.
                observe(toolkit, 0, intArrayOf(CODE_MCU_ON, CODE_ACC_ON))
                if (closed) return
                observe(toolkit, 0, intArrayOf(CODE_APP_ID), flag = 1)
                if (closed) return
                if (!observe(toolkit, MODULE_BT, intArrayOf(CODE_CALL_STATE), flag = 1)) {
                    AppLog.w("CarKeyReceiver: No FYT Bluetooth module. Not observing calls")
                }
            } catch (e: Exception) {
                AppLog.w("CarKeyReceiver: FYT hold registration failed: ${e.message}")
            }
        }

        private fun observe(toolkit: RemoteToolkit, moduleCode: Int, codes: IntArray, flag: Int = 0): Boolean {
            val module = toolkit.getRemoteModule(moduleCode) ?: return false
            if (moduleCode == 0) mainModule = module
            val callback = AAPCallback(moduleCode)

            // Flag 1 also pushes the current value at once, which replays the last key as a new press.
            for (code in codes) {
                module.register(callback, code, flag)
                registrations.add(Registration(module, callback, code))
                // disconnect() sets this before its own drain, so one of the two takes the entry.
                if (closed) {
                    dropRegistrations()
                    break
                }
            }

            return true
        }

        /** Takes each entry with poll(), so two callers cannot unregister one twice. */
        private fun dropRegistrations() {
            while (true) {
                val entry = registrations.poll() ?: return
                try {
                    entry.module.unregister(entry.callback, entry.code)
                } catch (e: Exception) {
                    AppLog.w("CarKeyReceiver: FYT unregister of code ${entry.code} failed: ${e.message}")
                }
            }
        }

        override fun onServiceDisconnected(p0: ComponentName) {
            AppLog.i("CarKeyReceiver: Disconnected from FYT Service")
            this.toolkit = null
            // That binder is dead: the next connect registers again.
            registrations.clear()
            mainModule = null
            hold?.onDisconnected()
        }

        private class Registration(val module: RemoteModule, val callback: ModuleCallback, val code: Int)

        private inner class AAPCallback(val moduleCode: Int) :
            ModuleCallback.Stub() {

            override fun update(
                updateCode: Int,
                ints: IntArray?,
                floats: FloatArray?,
                strings: Array<String>?,
            ) {

                if (moduleCode == MODULE_BT && updateCode == CODE_CALL_STATE) {
                    ints?.firstOrNull()?.let { hold?.onCallState(it) }
                }

                if (moduleCode == 0) {
                    when (updateCode) {
                        CODE_APP_ID -> ints?.firstOrNull()?.let { hold?.onAppId(it) }
                        CODE_MCU_ON, CODE_ACC_ON -> if ((ints?.firstOrNull() ?: 0) != 0) hold?.onPowerOn()
                        133 -> {
                            if (ints == null || ints.isEmpty())
                                return

                            val key = ints[0]
                            AppLog.i("CarKeyReceiver: Clicked key $key")

                            // assistant
                            if (key == 576) {
                                val carKeys = App.provide(context).carKeysManager
                                when (FytKeyTranslationPolicy.voiceAction(carKeys.isCarPlaySession, carKeys.isLearning)) {
                                    FytKeyTranslationPolicy.VoiceAction.SEARCH_CLICK -> receiver.handleClick(
                                        context, KeyEvent.KEYCODE_SEARCH, downTime = SystemClock.uptimeMillis(),
                                    )
                                    FytKeyTranslationPolicy.VoiceAction.TOGGLE_ASSISTANT -> receiver.toggleVoiceAssistant(context)
                                }
                                return
                            }

                            val settings = App.provide(context).settings
                            receiver.handleClick(
                                context, key,
                                FytKeyTranslationPolicy.sendCode(key, settings.keyBindings),
                            )
                        }
                    }
                }
            }
        }
    }
}
