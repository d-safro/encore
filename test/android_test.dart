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
}
