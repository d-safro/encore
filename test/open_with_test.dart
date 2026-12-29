// "Open with Encore" while Encore is already running: its Android side (Kotlin, which these tests can't run), held
// to what it relies on elsewhere.
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

const _app = 'android/app/src/main';

/// A file of a package this app uses, at the version it uses.
String package(String name, String path) {
  final config = jsonDecode(File('.dart_tool/package_config.json').readAsStringSync()) as Map<String, dynamic>;
  final root = (config['packages'] as List).firstWhere((p) => p['name'] == name)['rootUri'] as String;
  return File.fromUri(File('.dart_tool/').absolute.uri.resolve('$root/').resolve(path)).readAsStringSync();
}

void main() {
  final activity = File('$_app/kotlin/dev/safro/encore/MainActivity.kt').readAsStringSync();

  // Encore's Dart side asks for the file it was started with only once. A window opened later, on the engine that
  // still plays the music, kept its file for a question that never came.
  test('a file opened in a new window is handed to the Encore that already runs', () {
    final plugin = package('audio_service', 'android/src/main/java/com/ryanheise/audioservice/AudioServicePlugin.java');
    expect(plugin, contains('FlutterEngineCache.getInstance().get(flutterEngineId)')); // a running one is used again
    expect(plugin, contains('public static String getFlutterEngineId()'));
    expect(activity, contains('engineRan = FlutterEngineCache.getInstance().contains(AudioServicePlugin.getFlutterEngineId())'));
    expect(activity, contains('if (engineRan) opened?.let { filesChannel?.invokeMethod("open", listOf(it)) } else pendingOpen = opened'));
    expect(package('encore_core', 'lib/playback/local_open.dart'), contains("call.method == 'open' && call.arguments is List"));
  });

  // Two windows share one engine, which draws in the newest: the other stayed blank.
  test('there is only ever one Encore window', () {
    final manifest = File('$_app/AndroidManifest.xml').readAsStringSync();
    final main = RegExp(r'<activity\s+android:name="\.MainActivity"[^>]*>').firstMatch(manifest)!.group(0);
    expect(main, contains('android:launchMode="singleTask"'));
  });
}
