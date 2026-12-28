# Fields of audio_service's player service that PausedSleep.kt finds by name.
-keepclassmembers class com.ryanheise.audioservice.AudioService {
    static com.ryanheise.audioservice.AudioService instance;
    private android.os.PowerManager$WakeLock wakeLock;
}
