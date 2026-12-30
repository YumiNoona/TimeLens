import test from 'node:test'
import assert from 'node:assert/strict'
import {activity,allowance} from './analytics.js'

test('empty and sub-minute reports never divide by zero',()=>{
  const empty=activity('2026-12-29 · 0 min · 0 visits')
  assert.doesNotMatch(empty,/NaN|Infinity|seconds per visit/)
  const short='2026-12-29 · 0 min · 1 visits\nMaps · 0 min · 1 visits'
  assert.doesNotMatch(activity(short),/NaN|Infinity|%/)
  assert.match(activity(short,true),/100%/)
})
test('exhausted allowances use a full bar and zero time left',()=>{
  assert.match(allowance('Music · 123 min used / 120 min'),/▰{10}  0 min left/)
})
test('phone errors and older messages remain readable',()=>{
  for(const text of ['No connection','No limits yet','']){
    assert.equal(activity(text),text)
    assert.equal(allowance(text),text)
  }
})
