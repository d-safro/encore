// The remote on a paired watch, its phone side (Kotlin, which these tests can't run), held to the audio_service it
// reads the player from.
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

String kotlin(String name) => File('android/app/src/main/kotlin/dev/safro/encore/$name.kt').readAsStringSync();

/// A file of audio_service, at the version this app uses.
String audioService(String path) {
  final config = jsonDecode(File('.dart_tool/package_config.json').readAsStringSync()) as Map<String, dynamic>;
  final root = (config['packages'] as List).firstWhere((p) => p['name'] == 'audio_service')['rootUri'] as String;
  return File.fromUri(Uri.parse('$root/').resolve(path)).readAsStringSync();
}

void main() {
  // While the phone loads a song its media session says "buffering" and nothing about playing or paused: the watch
  // showed Play, and a tap on it to stop the music was told to play.
  test('a song that still loads on the phone counts as playing on the watch', () {
    final service = audioService('android/src/main/java/com/ryanheise/audioservice/AudioService.java');
    expect(service, contains('case buffering: return PlaybackStateCompat.STATE_BUFFERING;'));
    expect(service, contains('case loading: return PlaybackStateCompat.STATE_CONNECTING;'));
    expect(service, matches(RegExp(r'public boolean isPlaying\(\) \{\s*return playing;')));
    // (set before the session's new state goes out, which is when the watch is told)
    expect(service.indexOf('this.playing = playing;'), lessThan(service.indexOf('mediaSession.setPlaybackState(stateBuilder.build());', service.indexOf('void setState('))));
    expect(kotlin('PausedSleep'), contains('service()?.isPlaying == true'));
    expect(kotlin('WearRemoteService'), contains('playing = moving || (buffering && PausedSleep.setToPlay()),'));
  });
}
