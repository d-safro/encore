import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;

import 'package:encore_core/core/platform.dart';
import 'package:encore_core/core/settings.dart';
import 'package:encore_core/data/account.dart';
import 'package:encore_core/data/subsonic.dart';
import 'package:encore_core/data/usb_link.dart';

/// Music over a USB cable. With the phone plugged into the computer that runs the server, and `encore-usb`
/// running there (tools/encore-usb.sh: it asks adb to forward the phone's port 4533 to the computer's),
/// the server answers on the phone's own 127.0.0.1:4533. Then everything goes through the cable (browsing,
/// playing, downloads: see clientProvider): fast, and no Wi-Fi, internet or VPN needed.
///
/// True while the server answers through the cable. Checked every 10 s, when the app comes back, and when the
/// server changes; but only once the cable has been asked for on this phone (the card in Downloads, [switchOn]), and
/// only while the phone is plugged in with USB debugging on, which encore-usb needs. Any app on the phone can listen
/// on 127.0.0.1:4533, and the check carries your sign-in: whoever answers there could use it.
///
/// The phone app's own check, in place of encore_core's never-plugged-in one (see PhoneHost.overrides).
class PhoneUsbLink extends UsbLinkNotifier {
  static const port = 4533;
  static const _on = 'usbCable'; // looking for the cable, on this phone (not per server)
  static const _system = MethodChannel('encore/system');
  Timer? _timer;
  bool _checking = false;
  int _misses = 0; // checks in a row the cable didn't answer
  int _gen = 0; // goes up with each build: a check started for another server is dropped

  /// [u] taken through the cable (same path and login, so a server under e.g. /navidrome works too).
  static Uri viaCable(Uri u) => u.replace(scheme: 'http', host: '127.0.0.1', port: port);

  /// The server's address through the cable.
  static String cableBase(Credentials c) => viaCable(Uri.parse(c.base)).toString().replaceAll(RegExp(r'/+$'), '');

  /// The desktop is never "the phone on a cable": its own 127.0.0.1:4533 may be the server itself, without
  /// the extras (Settings › Server › Address on your home network covers that computer, see README).
  @visibleForTesting
  bool get onPhone => !isDesktop;

  @override
  bool build() {
    if (!onPhone) return false;
    ref.watch(accountProvider); // not clientProvider: that one follows this
    _gen++;
    _checking = false;
    _misses = 0;
    _timer?.cancel();
    _timer = Timer.periodic(const Duration(seconds: 10), (_) => check());
    ref.onDispose(() => _timer?.cancel());
    Future.microtask(check);
    return false;
  }

  /// Looks for the cable from now on.
  Future<void> switchOn() async {
    await prefs.setBool(_on, true);
    await check();
  }

  /// Plugged in, with USB debugging on? (MainActivity.kt)
  static Future<bool> _pluggedIn() async {
    try {
      return await _system.invokeMethod<bool>('usbDebugging') ?? false;
    } catch (_) {
      return false;
    }
  }

  @override
  Future<void> check() async {
    if (!onPhone) return;
    final creds = ref.read(accountProvider).value;
    if (creds == null || _checking || prefs.getBool(_on) != true) return;
    _checking = true;
    final gen = _gen;
    if (!await _pluggedIn()) {
      if (gen != _gen) return;
      _checking = false;
      if (state) state = false; // pulled out: no cable for sure
      return;
    }
    if (gen != _gen) return;
    var ok = false;
    final c = SubsonicClient(creds, via: cableBase(creds));
    try {
      final r = await http.get(c.url('ping')).timeout(const Duration(seconds: 3));
      ok = r.statusCode == 200 && r.body.contains('"ok"');
    } catch (_) {} finally {
      c.close();
    }
    if (gen != _gen) return; // signed in to another server meanwhile: this answer is for the old one
    _checking = false;
    // unplugged = two checks in a row without an answer (one slow answer while the cable is busy isn't)
    _misses = ok ? 0 : _misses + 1;
    final now = ok || (state && _misses < 2);
    if (now != state) state = now;
  }
}
