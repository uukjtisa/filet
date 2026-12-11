// Reads an issue written through one of the issue forms and says what it is missing.
//
// Issue forms can only mark a box required; they cannot refuse what is typed into it. A box
// answered with "." passes the form, and the report then reaches the tracker with nothing in the
// one place it was needed (the steps of a bug, most of all). This is the check the form cannot
// make. It is a pure function of the issue's body so it can be tested without GitHub.
//
// Decision: a report is labelled only when it cannot be acted on, not whenever a box is thin.
// An idea written into the wrong box is still an idea, and labelling it "needs info" would
// read as a brush-off. A bug with no steps anywhere is the case that genuinely stalls.

'use strict';

const MARKER = '<!-- filet-issue-guard -->';
const LABEL = 'needs info';

// The forms' own box titles. A body without them was not written through a form, and is left
// alone: a maintainer's issue, or one opened through the API.
const BUG = {
  what: 'What happened, and what you expected instead',
  steps: 'Steps to make it happen',
  proof: 'A screenshot or a screen recording',
};
const IDEA = {
  problem: 'What were you trying to do?',
  now: 'How you do it now',
  idea: 'What you have in mind',
};

/** The body's `### Title` sections, as title -> text. */
function sections(body) {
  const out = {};
  const parts = String(body || '').split(/^### +(.+?)\s*$/m);
  for (let i = 1; i + 1 < parts.length; i += 2) out[parts[i].trim()] = parts[i + 1].trim();
  return out;
}

/** What a box really holds: no "_No response_", no unedited "1. 2. 3." numbering. */
function substance(text) {
  return String(text || '')
    .replace(/_No response_/g, '')
    .replace(/^\s*\d+[.)]\s*$/gm, '')
    .trim();
}

const EMPTY_WORDS = new Set(['na', 'n/a', 'none', 'no', 'nothing', 'idk', 'same', 'see title', 'as title', 'as the title says', 'title', '-', '.']);

/** Whether a box was answered with nothing a reader can use: a dot, a dash, "n/a". */
function thin(text) {
  const s = substance(text);
  if (s.length < 4) return true;
  if (/^[\s.\-_,;:!?*'"`]+$/.test(s)) return true;
  return EMPTY_WORDS.has(s.toLowerCase().replace(/[.!]+$/, ''));
}

/** Whether a box holds a picture, a recording or a link to one. */
function hasMedia(text) {
  return /!\[[^\]]*\]\(|<img\b|<video\b|https?:\/\/\S+\.(png|jpe?g|gif|webp|mp4|mov|webm)\b|user-attachments\/assets\//i.test(String(text || ''));
}

/**
 * What the issue is missing.
 *
 * @returns {{form: 'bug'|'idea'|null, missing: string[], elsewhere: string|null, needsInfo: boolean}}
 *   `missing` names the boxes to fill; `elsewhere` names a box the description was written into
 *   instead, so the reply can say it was read.
 */
function review(body) {
  const s = sections(body);
  if (BUG.what in s && BUG.steps in s) {
    const missing = [];
    if (thin(s[BUG.what])) missing.push(BUG.what);
    if (thin(s[BUG.steps])) missing.push(BUG.steps);
    const proof = s[BUG.proof] || '';
    const elsewhere = missing.includes(BUG.what) && substance(proof).length >= 40 && !hasMedia(proof) ? BUG.proof : null;
    // The steps are what make a bug reproducible; a description alone is not enough to test a
    // fix against.
    const needsInfo = missing.includes(BUG.steps);
    return { form: 'bug', missing, elsewhere, needsInfo, media: hasMedia(proof) };
  }
  if (IDEA.problem in s && IDEA.now in s) {
    const all = [s[IDEA.problem], s[IDEA.now], s[IDEA.idea]].map(substance).join(' ');
    const missing = [IDEA.problem, IDEA.now].filter((k) => thin(s[k]));
    // An idea is actionable if it was written anywhere; only a report with nothing in it waits.
    const needsInfo = all.replace(/[\s.\-_]+/g, '').length < 30;
    return { form: 'idea', missing, elsewhere: null, needsInfo, media: false };
  }
  return { form: null, missing: [], elsewhere: null, needsInfo: false, media: false };
}

/** The reply posted on an issue that needs more, in the project's voice. */
function reply(r) {
  const lines = [MARKER, 'Thanks for taking the time to report this. Before I can act on it, it needs a little more:', ''];
  if (r.form === 'bug') {
    if (r.missing.includes(BUG.steps)) {
      lines.push('- **Steps to make it happen.** Numbered, from a fresh start: which screen you were on, what you tapped, and where the files were (on the phone, a card, a network share). These are what let me make it happen here and test a fix against it.');
    }
    if (r.missing.includes(BUG.what) && !r.elsewhere) {
      lines.push('- **What happened, and what you expected instead.** Both halves: what you saw, and what you thought would happen.');
    }
    if (!r.media) lines.push('- **A screenshot or a screen recording**, if you can. Drag the file straight into the issue.');
    if (r.elsewhere) {
      lines.push('', `Your description went into the "${r.elsewhere}" box. That's fine, it has been read.`);
    }
  } else {
    lines.push('- **What you were trying to do**, and **how you do it now**. A sentence or two each is plenty.');
  }
  lines.push('', 'Edit the issue to add them, and the *needs info* label comes off by itself.');
  return lines.join('\n');
}

const CLEARED = MARKER + '\nThanks, that has what it needs now.';

module.exports = { review, reply, sections, thin, hasMedia, MARKER, LABEL, CLEARED };
