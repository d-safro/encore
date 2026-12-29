// The search for the server at the other end of a USB cable. Any app on the phone can listen on 127.0.0.1:4533, so
// the sign-in goes there only when the cable was asked for and one with USB debugging is in.
import 'package:encore/phone/usb_card.dart';
import 'package:encore/phone/usb_link.dart';
import 'package:encore_core/core/settings.dart';
import 'package:encore_core/data/account.dart';
import 'package:encore_core/data/library.dart';
import 'package:encore_core/data/subsonic.dart';
import 'package:encore_core/data/usb_link.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:material_ui/material_ui.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _Acc extends AccountNotifier {
  @override
  Future<Credentials?> build() async => const Credentials('https://music.example.test', 'demo', 'made-up-pw');
}

class _Link extends PhoneUsbLink {
  @override
  bool get onPhone => true; // not the computer these tests run on
}

class _NoDownloads extends DownloadsNotifier {
  @override
  DownloadsState build() => const DownloadsState();
}

void main() {
  final binding = TestWidgetsFlutterBinding.ensureInitialized();
  var plugged = false;
  final asked = <Uri>[];

  setUp(() async {
    SharedPreferences.setMockInitialValues({});
    prefs = await SharedPreferences.getInstance();
    plugged = false;
    asked.clear();
    binding.defaultBinaryMessenger.setMockMethodCallHandler(
      const MethodChannel('encore/system'),
      (call) async => call.method == 'usbDebugging' ? plugged : null,
    );
  });

  /// The phone's cable link, signed in; what it asks on the port ends up in [asked].
  Future<ProviderContainer> start() async {
    final c = ProviderContainer(overrides: [
      accountProvider.overrideWith(_Acc.new),
      usbLinkProvider.overrideWith(_Link.new),
    ]);
    addTearDown(c.dispose);
    await c.read(accountProvider.future);
    c.listen(usbLinkProvider, (_, _) {});
    await pumpEventQueue();
    return c;
  }

  /// Something answers "ok" there, as the server or a stranger would.
  Future<void> listening(Future<void> Function() body) => http.runWithClient(
    body,
    () => MockClient((r) async {
      asked.add(r.url);
      return http.Response('{"subsonic-response":{"status":"ok","version":"1.16.1"}}', 200);
    }),
  );

  test('never used the cable: the sign-in is offered to nobody on the phone', () => listening(() async {
    plugged = true;
    final c = await start();
    await c.read(usbLinkProvider.notifier).check(); // the app came back
    expect(asked, isEmpty);
    expect(c.read(usbLinkProvider), isFalse);
  }));

  test('the cable is found once asked for, only while it is in, and also after a restart', () => listening(() async {
    var c = await start();
    final link = c.read(usbLinkProvider.notifier) as PhoneUsbLink;
    await link.switchOn();
    expect(asked, isEmpty); // nothing plugged in
    plugged = true;
    await link.check();
    expect(asked.single.toString(), startsWith('http://127.0.0.1:4533/rest/ping'));
    expect(c.read(usbLinkProvider), isTrue);
    plugged = false;
    await link.check();
    expect(asked, hasLength(1));
    expect(c.read(usbLinkProvider), isFalse);
    plugged = true;
    c = await start();
    expect(c.read(usbLinkProvider), isTrue);
  }));

  testWidgets('opening its card in Downloads asks for it', (t) async {
    await t.pumpWidget(ProviderScope(
      overrides: [
        accountProvider.overrideWith(_Acc.new),
        usbLinkProvider.overrideWith(_Link.new),
        downloadsProvider.overrideWith(_NoDownloads.new),
      ],
      child: const MaterialApp(home: Scaffold(body: UsbCard())),
    ));
    expect(prefs.getBool('usbCable'), isNull);
    await t.tap(find.text('Copy music over a USB cable'));
    await t.pumpAndSettle();
    expect(prefs.getBool('usbCable'), isTrue);
    await t.pumpWidget(const SizedBox());
  });
}
