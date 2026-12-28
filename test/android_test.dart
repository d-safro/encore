// The phone app's Android side (Kotlin, which these tests can't run), held to what it relies on elsewhere.
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

const _app = 'android/app/src/main';
String kotlin(String name) => File('$_app/kotlin/dev/safro/encore/$name.kt').readAsStringSync();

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
}
