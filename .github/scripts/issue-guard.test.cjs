// node --test .github/scripts/issue-guard.test.cjs
'use strict';

const test = require('node:test');
const assert = require('node:assert');
const { review, reply, thin } = require('./issue-guard.cjs');

const bug = (what, steps, proof = '_No response_') => [
  '### What happened, and what you expected instead', '', what, '',
  '### Steps to make it happen', '', steps, '',
  '### Does it happen every time?', '', 'Every time, following the steps above', '',
  '### A screenshot or a screen recording', '', proof, '',
].join('\n');

const idea = (problem, now, mind) => [
  '### What were you trying to do?', '', problem, '',
  '### How you do it now', '', now, '',
  '### What you have in mind', '', mind, '',
].join('\n');

test('a dot, a dash and n/a are thin; a sentence is not', () => {
  for (const t of ['.', '-', 'n/a', '_No response_', '..', 'idk', 'Same.']) assert.ok(thin(t), t);
  assert.ok(!thin('The list stayed empty after opening the zip.'));
});

test('unedited step numbers are thin', () => {
  assert.ok(thin('1.\n2.\n3.'));
});

test('a bug with dots for steps needs info, and the description in the picture box is noticed', () => {
  const r = review(bug('.', '.', 'I put my ip address and ticked no account needed, but the save button stays grey.'));
  assert.strictEqual(r.form, 'bug');
  assert.ok(r.needsInfo);
  assert.deepStrictEqual(r.missing, ['What happened, and what you expected instead', 'Steps to make it happen']);
  assert.strictEqual(r.elsewhere, 'A screenshot or a screen recording');
  const text = reply(r);
  assert.match(text, /Steps to make it happen/);
  assert.match(text, /has been read/);
  assert.doesNotMatch(text, /What happened, and what you expected/);
});

test('a bug with real steps does not need info', () => {
  const r = review(bug('The list stayed empty.', '1. Open Remotes\n2. Tap the share\n3. Tap a zip'));
  assert.ok(!r.needsInfo);
});

test('an attached picture is not asked for again', () => {
  const r = review(bug('.', '.', '![shot](https://github.com/user-attachments/assets/abc)'));
  assert.ok(r.media);
  assert.doesNotMatch(reply(r), /screen recording/);
});

test('an idea written into the third box is still an idea', () => {
  const r = review(idea('.', '.', 'When many tabs are open, + puts the new tab at the end, so I scroll back every time.'));
  assert.strictEqual(r.form, 'idea');
  assert.ok(!r.needsInfo);
});

test('an idea with nothing in it needs info', () => {
  assert.ok(review(idea('.', '.', '_No response_')).needsInfo);
});

test('a body not written through a form is left alone', () => {
  const r = review('Just a note from the maintainer.');
  assert.strictEqual(r.form, null);
  assert.ok(!r.needsInfo);
});
