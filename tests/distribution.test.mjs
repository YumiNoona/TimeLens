import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
const read = path => readFileSync(new URL('../'+path,import.meta.url),'utf8')

test('Play sources stay separate from family-control APKs',()=>{
  const play=read('android/play/build.gradle.kts')
  assert.match(play,/applicationId = "com\.veilafk\.timelens\.personal"/)
  assert.doesNotMatch(play,/\.\.\/(app|family|parent)\//)
  const manifest=read('android/play/src/main/AndroidManifest.xml')
  const uses=[...manifest.matchAll(/<uses-permission android:name="([^"]+)"/g)]
  assert.deepEqual(uses.map(m=>m[1]),['android.permission.PACKAGE_USAGE_STATS'])
  assert.doesNotMatch(manifest,/<(receiver|service|provider)\b/)
  const workflow=read('.github/workflows/android.yml')
  assert.match(workflow,/:play:bundleRelease/)
  assert.doesNotMatch(workflow,/:app:bundleRelease/)
})

test('website links, identity and product download choices',()=>{
  const home=read('web/index.html')
  for(const id of ['android','parent','chrome','firefox','brave','edge'])
    assert.ok(home.includes('/api/download?platform='+id))
  for(const file of ['index.html','docs.html','public/privacy.html']){
    const html=read('web/'+file)
    assert.ok(html.includes('src="/icon.png"'))
    assert.doesNotMatch(html,/github\.com\/YumiNoona|platform-note|#undefined/i)
    const ids=[...html.matchAll(/\sid="([^"]+)"/g)].map(m=>m[1])
    assert.equal(new Set(ids).size,ids.length)
    for(const match of html.matchAll(/href="#([^"]+)"/g)) assert.ok(ids.includes(match[1]),match[1])
  }
})
