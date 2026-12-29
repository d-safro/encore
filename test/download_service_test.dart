// The phone's download service (Kotlin, which these tests can't run), held to what it relies on in audio_service.
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

String _audioService(String name) {
  final config = jsonDecode(File('.dart_tool/package_config.json').readAsStringSync()) as Map<String, dynamic>;
  final root = (config['packages'] as List).firstWhere((p) => p['name'] == 'audio_service')['rootUri'] as String;
  final path = 'android/src/main/java/com/ryanheise/audioservice/$name.java';
  return File.fromUri(File('.dart_tool/').absolute.uri.resolve('$root/').resolve(path)).readAsStringSync();
}

void main() {
  final service = File('android/app/src/main/kotlin/dev/safro/encore/DownloadService.kt').readAsStringSync();

  // Swiping Encore away ended its Dart side, which does the downloading, while the notification went on about it.
  test('Encore swiped away goes on downloading: the download service holds the player service', () {
    // Encore's Dart side ends when the player service does, and only then (its window lets go of it)
    expect(_audioService('AudioServicePlugin'), matches(RegExp(r'void onDestroy\(\) \{\s*disposeFlutterEngine\(\);')));
    expect(_audioService('AudioService'), contains('class AudioService extends MediaBrowserServiceCompat'));
    expect(service, matches(RegExp(r'AudioService::class\.java[^}]*bindService\([^)]*BIND_AUTO_CREATE\)')));
    expect(service, matches(RegExp(r'override fun onDestroy\(\) \{[^}]*\}\s*try \{\s*unbindService\(player\)')));
  });

  test('the phone stays awake for as long as the service runs, and no longer', () {
    expect(service, matches(RegExp(r'override fun onCreate\(\) \{[\s\S]*PARTIAL_WAKE_LOCK[\s\S]*acquire\(AWAKE_MS\)[\s\S]*fun onDestroy')));
    expect(service, matches(RegExp(r'override fun onDestroy\(\) \{\s*awake\?\.let \{ if \(it\.isHeld\) it\.release\(\) \}')));
    expect(File('android/app/src/main/AndroidManifest.xml').readAsStringSync(), contains('android.permission.WAKE_LOCK'));
  });
}
