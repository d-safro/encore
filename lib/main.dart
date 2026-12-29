import 'dart:ui';

import 'package:encore_core/data/episode_alerts.dart';
import 'package:encore_core/run.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';

import 'phone/host.dart';

/// Encore for Android. Everything both apps share is in encore_core; PhoneHost adds the phone's own
/// pieces (the USB cable, Android's download notification and installer, the home-screen widget).
Future<void> main(List<String> args) => runEncore(const PhoneHost(), args);

/// The hourly look for new episodes, releases and concerts while Encore is closed: Android runs it in an engine of its
/// own (ChecksWorker.kt), which has only the plugins these checks use. One that needs another plugin adds it there.
@pragma('vm:entry-point')
Future<void> backgroundChecks() async {
  WidgetsFlutterBinding.ensureInitialized();
  DartPluginRegistrant.ensureInitialized();
  try {
    await initNotifications();
    await checkNewEpisodes();
    await checkNewReleases();
    await announceYearReview();
    await checkNewConcerts();
  } catch (_) {}
  await const MethodChannel('encore/checks').invokeMethod<void>('done');
}
