import { createHash, randomInt } from "node:crypto";

/**
 * The names people have within one report: a colour or a quality, and an animal. Given out by the server and
 * claimed in the same step, so that no two are alike there. They are words and nothing else: who somebody
 * is, is their key.
 */
const FIRST = "Amber Ashen Autumn Azure Bold Brave Bright Bronze Calm Cedar Clever Cloudy Cobalt Copper Coral Cosmic Crimson Curious Dapper Dusky Eager Early Ember Fern Frosty Gentle Gilded Ginger Golden Green Happy Hazel Honey Humble Indigo Ivory Jade Jolly Kind Lavender Lemon Lilac Lively Lucky Lunar Maple Marble Mellow Merry Minty Misty Mossy Nimble Noble Olive Opal Orange Patient Pearl Pepper Plucky Polar Purple Quick Quiet Rapid Red River Rosy Ruby Rustic Sandy Scarlet Sepia Silent Silver Sleepy Snowy Solar Spotted Spry Steady Stormy Sunny Swift Tawny Teal Tidy Topaz Velvet Violet Warm Wild Windy Winter Witty Woolly Blue".split(" ");
const ANIMAL = "Alpaca Badger Bat Beaver Bee Bison Bobcat Camel Caribou Cat Cheetah Cicada Civet Cod Condor Cougar Crab Crane Cricket Crow Deer Dingo Dolphin Donkey Dove Dragonfly Duck Eagle Eel Egret Elk Emu Falcon Ferret Finch Firefly Flamingo Fox Frog Gazelle Gecko Gibbon Giraffe Goat Goose Grouse Gull Hamster Hare Hawk Hedgehog Heron Hippo Hornbill Horse Hyena Ibex Ibis Iguana Impala Jackal Jaguar Jay Kestrel Kingfisher Kiwi Koala Lark Lemur Leopard Lion Lizard Llama Lobster Lynx Magpie Manatee Marmot Marten Mink Mole Moose Moth Mouse Newt Ocelot Octopus Okapi Orca Osprey Otter Owl Panda Panther Parrot Pelican Penguin Pigeon Pika Plover Pony Puffin Puma Quail Rabbit Raccoon Raven Reindeer Robin Salmon Seal Shrew Skunk Sloth Snail Sparrow Squid Squirrel Starling Stoat Stork Swan Tapir Tern Tiger Toad Toucan Trout Turtle Viper Vole Walrus Weasel Whale Wolf Wombat Woodpecker Wren Yak Zebra".split(" ");
export const PAIRS = FIRST.length * ANIMAL.length;

export const draw = (pick = randomInt) => `${FIRST[pick(FIRST.length)]} ${ANIMAL[pick(ANIMAL.length)]}`;

/** Whether [name] looks like one that is given out. A name typed for a review may not. */
export function looksGiven(name) {
  const [a, b, ...more] = String(name).trim().split(/\s+/);
  const has = (l, w) => l.some((x) => x.toLowerCase() === String(w).toLowerCase());
  return !!b && has(FIRST, a) && has(ANIMAL, b) && (more.length === 0 || (more.length === 1 && /^\d+$/.test(more[0])));
}

/** What somebody pretending to be from the project would call themselves. */
export function pretends(name) {
  const n = String(name).normalize("NFKD").toLowerCase().replace(/[^a-z0-9]/g, "");
  return /niccc|uukjtisa|filet|github|developer|maintainer|moderator|official|support|admin|owner/.test(n);
}

/**
 * Claims a name in [scope] for [who] and returns it. [want] is tried first. Holding is one HSETNX-like step
 * per try (SET NX), so two phones that ask in the same instant can't end up with the same one.
 */
export async function claimName(db, scope, who, { want = null, pick = randomInt } = {}) {
  const held = await db.one("GET", `nm:${scope}:of:${who}`);
  if (held) return held;
  for (let i = 0; i < 60; i++) {
    // Nearly full after a while of misses: a number makes room without end.
    const name = i === 0 && want && looksGiven(want) ? want : draw(pick) + (i > 40 ? ` ${2 + pick(9_998)}` : "");
    if ((await db.one("SET", `nm:${scope}:is:${name.toLowerCase()}`, who, "NX")) === "OK") {
      const mine = await db.one("SET", `nm:${scope}:of:${who}`, name, "NX");
      if (mine === "OK") return name;
      // The same phone asked twice at once: the first one stands, this one is given back.
      await db.one("DEL", `nm:${scope}:is:${name.toLowerCase()}`);
      return db.one("GET", `nm:${scope}:of:${who}`);
    }
  }
  throw new Error("no name left");
}

/** The drawn face of a name: a mirrored 5 by 5 pattern in a colour of its own. The app draws the same one. */
export function face(name) {
  const h = createHash("sha256").update(String(name).toLowerCase()).digest();
  const cells = [];
  for (let y = 0; y < 5; y++) for (let x = 0; x < 3; x++) if (h[y * 3 + x] & 1) cells.push([x, y], ...(x < 2 ? [[4 - x, y]] : []));
  return { hue: Math.round((h[20] * 256 + h[21]) / 65536 * 360) % 360, cells };
}

export function faceSvg(name) {
  const { hue, cells } = face(name);
  const d = cells.map(([x, y]) => `M${6 + x * 4} ${6 + y * 4}h4v4h-4z`).join("");
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32" width="64" height="64"><rect width="32" height="32" rx="16" fill="hsl(${hue},28%,22%)"/><path d="${d}" fill="hsl(${hue},52%,70%)"/></svg>`;
}
