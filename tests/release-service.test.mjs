import { test } from 'node:test';
import assert from 'node:assert/strict';
import { publicDownloadUrl, releaseVersion, selectLatestRelease } from '../server/github-release.js';

const assets = ['TimeLens.exe', 'TimeLens-Setup.exe', 'TimeLens-Firefox-Extension.zip', 'SHA256SUMS.txt'];
const release = (tag, extra = {}) => ({
  tag_name: tag,
  draft: false,
  prerelease: false,
  assets: assets.map(name => ({ name })),
  ...extra,
});

test('reset release line is eligible without admitting obsolete builds', () => {
  assert.equal(selectLatestRelease([release('v1.0.0'), release('v2.0.0')]).tag_name, 'v2.0.0');
  assert.equal(selectLatestRelease([release('v1.0.0')]).tag_name, 'v1.0.0');
});

test('website and app feed choose the greatest complete stable release', () => {
  const selected = selectLatestRelease([
    release('v7.3.0'),
    release('v7.5.0'),
    release('v8.0.0', { draft: true }),
    release('v9.0.0', { assets: [{ name: 'TimeLens.exe' }] }),
    release('v10.0.0-beta.1'),
  ], 'TimeLens-Setup.exe');
  assert.equal(selected.tag_name, 'v7.5.0');
  assert.equal(releaseVersion(selected.tag_name), '7.5.0');
});

test('Android-only releases update Android downloads independently of the Windows feed', () => {
  const apk = 'TimeLens-Android.apk';
  const bundle = 'TimeLens-Android.aab';
  const android = [apk, bundle, 'SHA256SUMS.txt'].map(name => ({ name }));
  const combined = [...assets, apk, bundle].map(name => ({ name }));
  const releases = [
    release('v1.0.0', { assets: combined }),
    release('v2.0.0', { assets: android }),
    release('v2.0.1', { assets: [{ name: apk }] }),
    release('v2.0.2', { assets: android, draft: true }),
    release('v2.0.3', { assets: android, prerelease: true }),
  ];
  assert.equal(selectLatestRelease(releases, apk).tag_name, 'v2.0.0');
  assert.equal(selectLatestRelease(releases, bundle).tag_name, 'v2.0.0');
  assert.equal(selectLatestRelease(releases).tag_name, 'v1.0.0');
  assert.equal(selectLatestRelease(releases, 'TimeLens-Setup.exe').tag_name, 'v1.0.0');
});

test('prerelease tags are not exposed to stable desktop updaters', () => {
  assert.throws(() => releaseVersion('v7.5.0-beta.1'));
});

test('update feed uses a configured HTTPS origin instead of request headers', () => {
  assert.equal(publicDownloadUrl('https://updates.example.test/some/path'),
    'https://updates.example.test/api/app-download');
  assert.throws(() => publicDownloadUrl('http://updates.example.test'), /HTTPS origin/);
  assert.throws(() => publicDownloadUrl('https://user:secret@updates.example.test'), /without credentials/);
});
