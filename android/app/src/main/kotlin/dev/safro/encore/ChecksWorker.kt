package dev.safro.encore

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.work.ListenableWorker
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.github.dart_lang.jni.JniPlugin
import com.github.dart_lang.jni_flutter.JniFlutterPlugin
import com.dexterous.flutterlocalnotifications.FlutterLocalNotificationsPlugin
import com.it_nomads.fluttersecurestorage.FlutterSecureStoragePlugin
import dev.fluttercommunity.workmanager.BackgroundWorker
import io.flutter.FlutterInjector
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.dart.DartExecutor
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugins.sharedpreferences.SharedPreferencesPlugin
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The hourly look for new episodes, releases and concerts: backgroundChecks in lib/main.dart, in a Flutter engine that
 * has only the plugins it needs. The workmanager plugin's own worker gives it every plugin of the app, and audio_service
 * then starts its player service, which starts the whole of Encore, without a window.
 */
class ChecksWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val done = CountDownLatch(1)
    private val main = Handler(Looper.getMainLooper())
    private var engine: FlutterEngine? = null // (used on the main thread only)

    override fun doWork(): Result {
        main.post {
            try {
                start()
            } catch (e: Exception) {
                Log.w("Encore", "Could not look for news in the background: $e")
                done.countDown()
            }
        }
        try {
            done.await(3, TimeUnit.MINUTES)
        } finally {
            main.post {
                engine?.destroy()
                engine = null
            }
        }
        return Result.success()
    }

    override fun onStopped() = done.countDown()

    private fun start() {
        if (isStopped) return
        val e = FlutterEngine(applicationContext, null, false) // false: without the app's plugins
        engine = e
        e.plugins.add(JniPlugin()) // (what the settings are read through)
        e.plugins.add(JniFlutterPlugin())
        e.plugins.add(SharedPreferencesPlugin())
        e.plugins.add(FlutterSecureStoragePlugin())
        e.plugins.add(FlutterLocalNotificationsPlugin())
        MethodChannel(e.dartExecutor.binaryMessenger, "encore/checks").setMethodCallHandler { call, result ->
            if (call.method == "done") {
                result.success(null)
                done.countDown()
            } else {
                result.notImplemented()
            }
        }
        val bundle = FlutterInjector.instance().flutterLoader().findAppBundlePath()
        e.dartExecutor.executeDartEntrypoint(DartExecutor.DartEntrypoint(bundle, "backgroundChecks"))
    }

    /** Puts [ChecksWorker] in the place of the plugin's worker, also for the job a phone already has. */
    object Factory : WorkerFactory() {
        override fun createWorker(
            appContext: Context,
            workerClassName: String,
            workerParameters: WorkerParameters,
        ): ListenableWorker? =
            if (workerClassName == BackgroundWorker::class.java.name) ChecksWorker(appContext, workerParameters) else null
    }
}
