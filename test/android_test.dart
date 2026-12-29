// The phone app's Android side (Kotlin, which these tests can't run), held to what it relies on elsewhere.
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

const _app = 'android/app/src/main';
String kotlin(String name) => File('$_app/kotlin/dev/safro/encore/$name.kt').readAsStringSync();

/// A file of a package this app uses, at the version it uses.
String package(String name, String path) {
  final config = jsonDecode(File('.dart_tool/package_config.json').readAsStringSync()) as Map<String, dynamic>;
  final root = (config['packages'] as List).firstWhere((p) => p['name'] == name)['rootUri'] as String;
  // (a path dependency's is relative to .dart_tool)
  return File.fromUri(File('.dart_tool/').absolute.uri.resolve('$root/').resolve(path)).readAsStringSync();
}

void main() {
  // Flutter's deep links are on unless switched off: the address of a music file opened with Encore was then
  // taken for a page of the app, and "Page Not Found" was all you saw.
  test('a music file opened with Encore is not taken for a page of the app', () {
    expect(File('$_app/AndroidManifest.xml').readAsStringSync(), contains('android.intent.action.VIEW'));
    expect(
      kotlin('MainActivity'),
      matches(RegExp(r'^ *override fun shouldHandleDeeplinking\(\)(: Boolean)? = false$', multiLine: true)),
    );
  });

  // The remote on a paired watch knows whether the phone's song is liked by its heart button, in the media session.
  // It went by the button's words, which encore_core then changed: the watch's heart stayed hollow for good.
  test("the watch's heart goes by the heart the player shows for a liked song", () {
    final m = RegExp(r'"toggleStar" \}\?\.icon == R\.drawable\.(\w+)').firstMatch(kotlin('WearRemoteService'));
    expect(m, isNotNull);
    final icon = m!.group(1);
    expect(File('$_app/res/drawable/$icon.xml').existsSync(), isTrue);
    expect(
      package('encore_core', 'lib/playback/handler.dart'),
      matches(RegExp("androidIcon: starred \\? 'drawable/$icon' : 'drawable/(?!$icon')")),
    );
  });

  // audio_service keeps the phone's processor awake for as long as music is paused; PausedSleep gives that back,
  // through two fields of the plugin's player service that only its source promises.
  test('paused music lets the phone sleep: the parts of audio_service it goes through are there', () {
    final service = package('audio_service', 'android/src/main/java/com/ryanheise/audioservice/AudioService.java');
    expect(service, contains('static AudioService instance;'));
    expect(service, contains('private PowerManager.WakeLock wakeLock;'));
    expect(service, contains('public boolean isPlaying()'));
    // playing again takes the lock again, if it isn't held
    expect(service, matches(RegExp(r'void enterPlayingState\(\) \{[^}]*acquireWakeLock\(\);')));
    expect(service, matches(RegExp(r'void acquireWakeLock\(\) \{\s*if \(!wakeLock\.isHeld\(\)\)\s*wakeLock\.acquire\(\);')));
    // by name, so the release build must keep the names
    final kept = File('android/app/proguard-rules.pro').readAsStringSync();
    expect(kept, contains('class com.ryanheise.audioservice.AudioService {'));
    for (final f in ['instance', 'wakeLock']) {
      expect(kotlin('PausedSleep'), contains('field("$f")'));
      expect(kept, matches(RegExp(' $f;')));
    }
    // it's told by the home-screen widget, which hears of every play and pause (also with no widget placed)
    expect(kotlin('EncoreWidget'), contains('PausedSleep.playerChanged()'));
    expect(package('encore_core', 'lib/playback/widget_sync.dart'), contains("'dev.safro.encore.EncoreWidget'"));
  });

  // The workmanager plugin's worker gives its engine every plugin; audio_service's then starts all of Encore, unseen.
  test("the hourly look for news doesn't start the whole app: its own worker, with only the plugins it needs", () {
    final worker = kotlin('ChecksWorker');
    expect(worker, contains('FlutterEngine(applicationContext, null, false)'));
    expect(worker, contains('workerClassName == BackgroundWorker::class.java.name'));
    expect(worker, isNot(contains('import com.ryanheise')));
    expect(kotlin('EncoreApplication'), contains('setWorkerFactory(ChecksWorker.Factory)'));
    final manifest = File('$_app/AndroidManifest.xml').readAsStringSync();
    expect(manifest, matches(RegExp(r'androidx\.work\.WorkManagerInitializer"\s+[^>]*tools:node="remove"')));
    // both ends of what it runs
    final dart = File('lib/main.dart').readAsStringSync();
    final entry = RegExp(r'DartEntrypoint\(bundle, "(\w+)"\)').firstMatch(worker)!.group(1);
    expect(dart, contains("@pragma('vm:entry-point')\nFuture<void> $entry()"));
    final channel = RegExp(r'binaryMessenger, "([^"]+)"').firstMatch(worker)!.group(1);
    expect(dart, contains("MethodChannel('$channel').invokeMethod<void>('done')"));
    // the same looks as the plugin's worker would take
    final core = package('encore_core', 'lib/data/episode_alerts.dart');
    final body = core.substring(core.indexOf('void episodeCheckDispatcher()'), core.indexOf('Timer? _desktopChecks'));
    for (final m in RegExp(r'await (\w+)\(\);').allMatches(body)) {
      expect(dart, contains('await ${m.group(1)}();'));
    }
  });

  // Until the phone sleeps, downloads go on after a pause: a playlist downloaded overnight must not crawl.
  test('paused music keeps the phone awake for as long as songs download', () {
    expect(kotlin('PausedSleep'), matches(RegExp(r'Runnable \{\s*if \(DownloadService\.downloading\) return@Runnable playerChanged\(\)')));
    expect(kotlin('DownloadService'), matches(RegExp(r'downloading = count > 0\s*if \(count == last\) return')));
  });
}
