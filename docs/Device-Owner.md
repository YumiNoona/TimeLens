# TimeLens Device Owner setup and removal

This guide applies to the local build with **Set up with a PC**. The published 5.0.0 APK predates these controls. TimeJudge never needs device ownership.

## Before you start

Use an authorized, backed-up test phone. Android gives a Device Owner broad authority over the entire device. Android normally provisions this role during initial setup. The helper uses the Android development path. The helper and TimeLens never request a factory reset or delete accounts. Android can refuse setup or leave policies behind after removal. Data retention and banking compatibility cannot be guaranteed.

Keep using the dashboard on an existing phone with accounts, a second user, a work profile or another administrator. Never remove accounts or profiles just to pass a check. This helper requires Android's owner listing command. It stops if a check is unavailable.

## Check eligibility on Windows

1. Install the signed TimeLens build containing these controls. Verify your backup before changing management.
2. Use a trusted PC with Android SDK Platform Tools. Connect by USB, authorize debugging on the phone and run `adb devices`. Keep the serial private.
3. From the project root, run the following in PowerShell, replacing SERIAL with the exact device serial.

```powershell
.\scripts\TimeLens-Owner.ps1 -Serial SERIAL
```

This is a read-only check. It checks the primary user, app installation, existing owners, profiles and account count. The account names stay on the phone. Passing does not guarantee enrollment.

## Enroll

1. In TimeLens open **Settings → Security → Blocking protection** and set a blocking PIN. Store it securely. Losing it can prevent removal.
2. Choose **Set up with a PC**, verify the blocking PIN and leave the page open. The approval lasts three minutes and is consumed by one helper check.
3. On the same trusted PC run the following command.

```powershell
.\scripts\TimeLens-Owner.ps1 -Serial SERIAL -Enroll
```

4. Tap **Refresh owner status**. If setup fails, review Android's admin settings. Do not delete accounts, reset the phone or retry on another device. Disconnect the cable, turn off USB debugging and revoke debugging authorizations.

The PIN protects the TimeLens helper and in-app controls. Android controls the underlying ADB commands independently. Never share authorized debugging access. No PIN is entered on the PC.

## Use and remove

For managed limits, save an allowance in **Block → Apps**. Allow Usage access, choose **Managed apps** and select only the apps you want to pause. Suspended apps lose notifications. Leave banking, emergency and medical apps out. **Start live** starts monitoring. **Stop live** releases app suspensions while keeping management. **Stop limits and release policies** keeps Device Owner enrollment too.

To remove management open **Settings → Security → Blocking protection → Remove Device Owner → Continue to PIN**. Verify the blocking PIN on the phone. TimeLens requests release of its managed apps, install restrictions, clock protection and uninstall restriction before clearing ownership. Local settings, history and PIN remain. A clock previously switched to automatic time stays automatic. Family links, Accessibility and ordinary limits are separate. Review them separately.

If removal is incomplete, keep TimeLens installed and review the owner and policy status. Some changes may already have taken effect. Retry after resolving the reported restriction. Do not assume you can re-enroll. Android describes [clearDeviceOwnerApp](https://developer.android.com/reference/android/app/admin/DevicePolicyManager#clearDeviceOwnerApp(java.lang.String)) as a deprecated, best-effort testing API. See [Android provisioning guidance](https://developer.android.com/work/dpc/dedicated-devices).

## Verification scope

Tested on Android 15 on Android_Emulator with a separate temporary data image, no accounts, a single user and a debug build. The opt-in OwnerRoundTripTest requires the ownerTest instrumentation argument temporary-emulator, an installed Chrome, Usage access and at least one minute of unlocked activity. Run the helper when the test shows its approval screen. Never run this test against a personal installation. The test checks PIN rejection, actual Device Owner state, Chrome suspension and release, Settings availability, install and uninstall policies, a sample file, a saved allowance and the saved PIN hash. It does not establish compatibility with real banking apps or guarantee retention of third-party data.
