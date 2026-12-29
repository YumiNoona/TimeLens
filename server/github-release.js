const githubApi = 'https://api.github.com';
const minimumReleaseMajor = 1;

function repository() {
  return process.env.GITHUB_REPOSITORY || 'YumiNoona/TimeLens';
}

function requestHeaders(accept = 'application/vnd.github+json') {
  const headers = {
    Accept: accept,
    'User-Agent': 'TimeLens-Release-Service',
    'X-GitHub-Api-Version': '2022-11-28',
  };
  if (process.env.GITHUB_TOKEN) headers.Authorization = `Bearer ${process.env.GITHUB_TOKEN}`;
  return headers;
}

async function githubFetch(url, accept) {
  const response = await fetch(url, {
    headers: requestHeaders(accept),
    redirect: 'follow',
    cache: 'no-store',
    signal: AbortSignal.timeout(10000),
  });
  if (!response.ok) {
    const privateHint = response.status === 404 && !process.env.GITHUB_TOKEN
      ? ' Configure GITHUB_TOKEN when the repository is private.'
      : '';
    throw new Error(`GitHub returned ${response.status}.${privateHint}`);
  }
  return response;
}

export function applicationAssetName() {
  return process.env.GITHUB_RELEASE_ASSET || 'TimeLens.exe';
}

export function installerAssetName() {
  return process.env.GITHUB_DOWNLOAD_ASSET || 'TimeLens-Setup.exe';
}

export function publicDownloadUrl(configuredOrigin = process.env.TIMELENS_PUBLIC_ORIGIN || 'https://timelens.venusapp.in') {
  const origin = new URL(configuredOrigin);
  if (origin.protocol !== 'https:' || origin.username || origin.password)
    throw new Error('TIMELENS_PUBLIC_ORIGIN must be an HTTPS origin without credentials.');
  return new URL('/api/app-download', origin.origin).toString();
}

function stableVersion(tagName) {
  const value = String(tagName || '').replace(/^v/i, '');
  if (!/^\d+\.\d+\.\d+$/.test(value)) return null;
  const parts = value.split('.').map(Number);
  return parts.every(Number.isSafeInteger) ? parts : null;
}

export function selectLatestRelease(releases, assetName = applicationAssetName()) {
  const android = assetName === 'TimeJudge.apk' || assetName === 'TimeLens-Android.apk' || assetName === 'TimeLens-Android.aab';
  const requiredAssets = android
    ? [assetName, 'SHA256SUMS.txt']
    : [applicationAssetName(), installerAssetName(), assetName, 'SHA256SUMS.txt'];
  return releases
    .filter((candidate) => {
      const version = stableVersion(candidate.tag_name);
      const assetNames = new Set((candidate.assets || []).map((asset) => asset.name));
      return !candidate.draft && !candidate.prerelease && version && version[0] >= minimumReleaseMajor &&
        requiredAssets.every((name) => assetNames.has(name));
    })
    .sort((left, right) => {
      const a = stableVersion(left.tag_name);
      const b = stableVersion(right.tag_name);
      for (let index = 0; index < 3; index++) {
        if (a[index] !== b[index]) return b[index] - a[index];
      }
      return 0;
    })[0];
}

export async function getLatestRelease(assetName = applicationAssetName()) {
  const response = await githubFetch(`${githubApi}/repos/${repository()}/releases?per_page=50`);
  const releases = await response.json();
  const release = selectLatestRelease(releases, assetName);
  if (!release) throw new Error(`No production TimeLens release v${minimumReleaseMajor} or later contains the required assets.`);

  const asset = release.assets.find((candidate) => candidate.name === assetName);
  return { release, asset };
}

export async function getReleaseChecksum(release, assetName) {
  const checksumAsset = release.assets?.find((asset) => asset.name === 'SHA256SUMS.txt');
  if (!checksumAsset) throw new Error('The latest release does not contain SHA256SUMS.txt.');
  const response = await githubFetch(checksumAsset.url, 'application/octet-stream');
  const checksums = await response.text();
  const escapedName = assetName.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const match = checksums.match(new RegExp(`^([a-fA-F0-9]{64})\\s+\\*?${escapedName}$`, 'm'));
  if (!match) throw new Error(`SHA256SUMS.txt has no checksum for ${assetName}.`);
  return match[1].toLowerCase();
}

export async function assetRedirectUrl(asset) {
  const response = await fetch(asset.url, {
    headers: requestHeaders('application/octet-stream'),
    redirect: 'manual',
    cache: 'no-store',
    signal: AbortSignal.timeout(10000),
  });
  if (response.status !== 302) {
    throw new Error(`GitHub asset authorization returned ${response.status} instead of a redirect.`);
  }
  const location = response.headers.get('location');
  if (!location) throw new Error('GitHub did not return a release download URL.');
  const downloadUrl = new URL(location);
  if (downloadUrl.protocol !== 'https:') throw new Error('GitHub returned a non-HTTPS asset URL.');
  return downloadUrl.toString();
}

export function releaseVersion(tagName) {
  const version = String(tagName || '').replace(/^v/i, '');
  if (!/^\d+\.\d+\.\d+$/.test(version)) {
    throw new Error('The latest release tag is not a supported semantic version.');
  }
  return version;
}
