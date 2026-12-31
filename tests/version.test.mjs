import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = path => readFileSync(new URL(`../${path}`, import.meta.url), 'utf8');
test('desktop, dashboard, website and installer share a release version', () => {
  const dashboard = JSON.parse(read('src/TimeLens.Dashboard/package.json')).version;
  assert.equal(JSON.parse(read('web/package.json')).version, dashboard);
  assert.match(read('src/TimeLens.TrayApp/TimeLens.TrayApp.csproj'), new RegExp(`<Version>${dashboard.replaceAll('.', '\\.')}</Version>`));
  assert.ok(read('installer/TimeLens.iss').includes(`#define AppVersion "${dashboard}"`));
  assert.ok(read(`docs/releases/${dashboard}.md`).includes(`TimeLens ${dashboard}`));
  for (const directory of ['web', 'src/TimeLens.Dashboard']) {
    const lock = JSON.parse(read(`${directory}/package-lock.json`));
    assert.equal(lock.version, dashboard);
    assert.equal(lock.packages[''].version, dashboard);
  }
});

test('Android release metadata matches the app and its download page', () => {
  const gradle = read('android/app/build.gradle.kts');
  const version = gradle.match(/versionName = "(\d+\.\d+\.\d+)"/)?.[1];
  const code = gradle.match(/versionCode = (\d+)/)?.[1];
  assert.ok(version && code);
  assert.ok(read('android/README.md').includes(`Version ${version} uses build code ${code}`));
  assert.ok(read('web/index.html').includes(`ANDROID · ${version}`));
  const parent = read('android/parent/build.gradle.kts').match(/versionName = "(\d+\.\d+\.\d+)"/)?.[1];
  assert.equal(parent, version);
  for (const page of ['web/index.html', 'web/docs.html']) {
    const html = read(page);
    for (const [platform, app] of [['android', 'TimeLens'], ['parent', 'TimeJudge']]) {
      assert.ok(html.includes(`href="/api/download?platform=${platform}">${app} ${version} APK`),
        `${page} must link to the current ${app} APK`);
    }
  }
  assert.ok(read(`docs/releases/${version}-android.md`).includes(`TimeLens ${version}`));
});
