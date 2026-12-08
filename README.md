# USB Boost

USB Boost is an Android app that can block internet access for apps selected on the phone. It is meant for use while the phone shares mobile data with a computer over USB tethering.

## What this first version does

- Shows launchable apps installed on the phone.
- Selects every shown app with one button; system components without a launcher are not included.
- Uses Android's local VPN permission to discard network packets from apps you select.
- Leaves unselected apps outside the filter.
- Shows the number of packet bytes intercepted by the filter.
- Shows a rolling five-minute graph of blocked traffic.
- Shows estimated device-wide receive/transmit byte rates and a paired five-minute RX/TX graph while the filter is running.
- Shows a rolling five-hour graph of HTTPS response time and a manual network test button.
- Keeps a lifetime packet-drop total and a daily history graph for the last 30 days.
- Shows a pulsing, indeterminate progress notification while the filter runs, plus a live terminal-style activity log in the app.
- Runs a 250,000-byte download check every five minutes while the filter is active.
- Plays the phone's notification sound when a speed check measures 5–10 MB/s, then shows a quiet reminder five seconds later; the alert links to airplane mode settings.
- Offers a shortcut to Android's wireless settings for USB tethering.
- Checks GitHub Releases first. If no release exists, it finds the newest successful Actions build, downloads its artifact, extracts the APK, and opens Android's installer.
- Uses a dark interface with green status text.

The charts and byte counter report packet data observed by the filter. They are estimates of traffic discarded for selected phone apps, not a measurement of exact mobile data saved.
The RX/TX chart uses Android's device-wide `TrafficStats` counters. It can include Wi-Fi, mobile, tethered, and test traffic; Android does not expose a simple per-USB-tether graph to an ordinary app.
The speed check uses Cloudflare's public download measurement endpoint. At 250 KB every five minutes, continuous use can consume about 72 MB of mobile data per day.
The displayed response time measures the HTTPS request through the server's first response; it is not an ICMP ping or a packet-loss measurement. The manual test also downloads 250 KB and is available while the filter is running.

## Limits to know

This app cannot increase the speed of a mobile tower or change a carrier data plan. Blocking background apps can reduce competition for the phone's connection, but it cannot fix an overloaded carrier network. The speed check now measures the response body after the connection is established; it improves the estimate, not the connection itself.
The firewall intentionally discards packets from apps you select. It is not a traffic-forwarding accelerator and cannot guarantee zero packet loss or reduce latency on the mobile carrier's network.

Android's local VPN filter applies to the selected apps on the phone. USB tethering is managed by Android system components, so this app does not promise that computer traffic will bypass the filter on every phone. Test USB tethering on your own device before relying on it. Android permits one active VPN at a time; starting USB Boost may stop another VPN.

Android requires the user to enable USB tethering in system settings. This app cannot reliably switch USB tethering on or auto-start the filter when a cable is connected on ordinary, non-rooted phones.
The app also cannot switch airplane mode. When a speed check reaches 5–10 MB/s, it sends a sound notification. You can open airplane mode settings yourself and use the five-second reminder to remember to switch it back off.

## Build

The GitHub Actions workflow builds a debug APK on pushes to main and stores it as a workflow artifact. When there is no GitHub Release, the in-app update button downloads that artifact directly. Release tags build a signed APK and publish it as usb-boost.apk.
Each Actions debug build may have a different signing certificate. Android can refuse to install it over a build signed with another key. For reliable in-place updates, configure the private release signing key described below and install signed releases; never put that private key in the public repository.

The project uses Android Gradle Plugin 9.5.3 and Gradle 9.6.0. Android's official compatibility table lists Gradle 9.6.0 as the minimum for AGP 9.5.

## Enable signed releases and one-tap update checks

Keep the release signing key private. Do not commit the key or passwords to this public repository.

1. Create a release key named usb-boost-release.jks with alias usb-boost.
2. In the repository's Settings → Secrets and variables → Actions, add these repository secrets:
   - USB_BOOST_KEYSTORE_BASE64: the base64 text of the JKS file.
   - USB_BOOST_STORE_PASSWORD: the keystore password.
   - USB_BOOST_KEY_ALIAS: usb-boost.
   - USB_BOOST_KEY_PASSWORD: the key password.
3. Push a version tag such as v1.0.1. The workflow signs the APK and attaches it to a GitHub Release.
4. In USB Boost, tap Check updates. Android still asks before installing the APK and may first ask you to allow installs from USB Boost.

On Windows PowerShell, convert the JKS file to base64 for the first secret with:

    [Convert]::ToBase64String([IO.File]::ReadAllBytes("usb-boost-release.jks"))

If the signing key is lost, Android will not accept future releases as in-place updates. Keep a secure backup.

