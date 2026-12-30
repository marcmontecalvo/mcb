# Combat

How a bot fights: which weapon and style it uses against each target, when it eats, drinks or runs,
and how that is measured. The same rules serve self-defence, an ordered attack and an arena match.
What has been proven is in [STATUS.md](STATUS.md), and what is next is in
[ROADMAP.md](ROADMAP.md#combat-and-arena).

| For | Read |
|---|---|
| When a bot defends itself, and the settings for it | [COMPANION.md](COMPANION.md#self-defence) |
| The arenas and how to add one | [ARENAS.md](ARENAS.md) |
| Matches, kits, the lobby and the arena server | [ARENA_RUNTIME.md](ARENA_RUNTIME.md), [LOBBY_MENU.md](LOBBY_MENU.md) |
| Several bots fighting as a team | [TEAM_COORDINATION.md](TEAM_COORDINATION.md) |
| Damage, cooldowns and enchantments in this game version | [COMBAT_MECHANICS_26.3.md](COMBAT_MECHANICS_26.3.md) |
| What the body can do in a fight, move by move | [COMPANION_ABILITIES.md](COMPANION_ABILITIES.md), [design/COMBAT_ABILITIES_2026-12-18.md](design/COMBAT_ABILITIES_2026-12-18.md) |
| The order in which mobs and bosses are taken on | [design/MOB_LADDER_2026-12-18.md](design/MOB_LADDER_2026-12-18.md) |

## Principles

These are the owner's decisions.

- Each weapon is used properly. The bot never clicks as fast as it can: it waits for the cooldown and
  takes the critical hit when there is one.
- Each target gets its own method. Hunting an animal is not fighting a mob, and a creeper, a skeleton
  and a zombie are not fought alike.
- Walking away and escaping look different. A bot walks away from something that is not pressing it,
  and sprint-jumps when it has to get out.
- A mace is an opener. The bot smashes after a wind-charge launch or an elytra dive, then carries on
  with a sword or an axe. It does not climb a ledge to drop from.
- Every ability is always on. None is switched off for a task or a test.
- Numbers come from the game's own code, collected in the mechanics page, not from a wiki.

## Who decides what

The `combat` unit in `mcb-core` decides, and knows nothing about the running game. The mod carries the
decision out every tick, because a critical hit or a bow release cannot wait for anything slower.

| Part | Classes |
|---|---|
| Whether to fight, walk away or escape | `Guard`, `GuardAction`, `DefensePolicy` |
| The style and the weapon for a target | `Tactics`, `Profiles`, `Weapons` |
| Which target an ordered fight takes next | `TargetPicker`, `Pursuit`, `FoeWeights`, `Tally` |
| Food and potions | `UsePicker`, `Medic`, `Marks` |
| Getting away: pearls, gliding, digging in | `Pearls`, `Glides`, `Burrow` |
| Closing in on a far foe with a Riptide trident | `Surge` (which throw hits), `Surger` (when to draw and let go), both in the route unit |
| Room for a mace smash | `Scene` |
| What a team agrees on by itself | `Squad`, `TeamBook`, `MatchView` |
| Team orders and boss fights | `Directive`, `BossPlan` |
| Carrying it out in the mod | `CombatLogic`, `CritForecast`, `LanceLogic`, `ShieldLogic`, `GearLogic`, `EscapeLogic` |

## Styles by target

For each target the bot goes down a list of styles and takes the first one its kit and the place allow.
The table is `Profiles`.

| Target | Styles, in order |
|---|---|
| Zombie, husk, drowned, zombie villager, vindicator | smash, melee, shoot |
| Spider, cave spider, hoglin, zoglin, piglin brute, wither skeleton, player | melee, smash, shoot |
| Silverfish, endermite, slime, magma cube, witch | melee, shoot |
| Breeze, vex | melee |
| Evoker (taken before the others) | shoot, throw, melee |
| Skeleton, stray, bogged, pillager, illusioner | shoot, throw, melee |
| Creeper | shoot, spear charge, throw, hit and back off |
| Ravager | smash (with no shield, only when the smashes alone kill it), behind the shield, shoot, throw |
| Phantom | shoot, throw |
| Blaze | shoot, throw, melee when it comes down |
| Ghast | shoot from up to 30 blocks, throw, or stand and hit its fireballs back |
| Piglin, zombified piglin | melee, shoot; only while it is after a player, or by order |
| Enderman | melee, and it is never looked at |
| Warden, guardian, elder guardian, ender dragon, wither | never engaged in self-defence |
| Anything else | an animal, so it is hunted |

An animal is shot when there are arrows. Otherwise the bot picks the weapon that needs the fewest ticks,
then the one that wears least, and never one about to break.

In "melee", a spear with Lunge carried beside a sword or axe opens the fight: one jab from past a sword's reach carries the bot
in, then the sword or axe takes over. It does so against players, and against a mob only when that costs no extra swing.

## Choosing the weapon

Weapons are ranked by what their hit does to this target: base damage, the enchantments that count
against it (Smite on a zombie, not on a spider) and the armor it wears. The time to kill is the number of
hits less one, times the weapon's cycle.

- A trident is thrown only when it has Loyalty.
- A bow counts only with arrows.
- A smash needs a clear column above, must beat a plain swing, must not splash a teammate, and must not
  risk a fall below the health floor if it misses.

### A lone spear

With a sword or axe beside it, a spear only opens the fight. Alone it is the weapon (`LancePass`, stepped by the fight):

- **Against mobs that press in:** charge, run off from all of them, turn, and charge again. A charge hurts only when the spear
  comes on fast enough (4.6 blocks a second between the two), and a slow touch uses up the half second in which no other
  counts. So the bot turns only where its run-up makes the first touch a good one. A moving body reaches on by the length
  of its last move, and what the spear touches before it is ready does not count at all.
- **Against archers:** no running off, arrows are faster. The bot stays on them. One that backs off is a little too quick for
  a run, so the bot jumps right at the touch: the first tick of a sprint jump is the fastest there is. Until it is fast
  enough to hurt, it holds the point up over their heads (`LancePass.low`), so no slow touch spends the charge. The gap is
  measured along the spear (`alongTo`): a mob met at an angle is farther off that way than its nearest corner.
- **An archer too near for that:** a few steps back with the spear held out, to 3.4 blocks, then the jump. It jabs only with
  a wall behind it: a jab does a fifth of a charge's damage.
- **Hurt down to its floor,** it still makes the charge that kills the last archer (`LancePass.finishes`).
- With a creeper near, against a player, in water, or too hungry to sprint, the older charge (`LanceLogic`) does it.

With a bow as well, the bow takes the archers and the spear takes what presses in. An archer that comes within four blocks
is stabbed, from the spear's own reach.

## Shields and armor

`GearLogic` wears the best piece carried for each slot, judged against the kind of damage coming in,
since each protection enchantment stops only its own kind. An equally good worn piece stays on. A shield
goes in the off hand unless something that is not gear, such as a totem, is already there.

A shield blocks five ticks after it is raised, and a raised one slows the body. So `ShieldLogic` raises it
when a melee mob will be in reach before a later raise would work, and lowers it the tick a strike is
ready. A ravager is the exception: its bite is met with the shield, and the strike comes in the opening
after it. A charging vex is met the same way, bow in hand or not, unless a vindicator or another walker is near
enough to hit the bot while it stands there, or its blow would cost less than a fifth of the health left. Through
netherite with Protection IV a vex takes 1.5, and a swarm would otherwise hold the shield up for good.

An evoker's fangs go through armor and shields, so `FangLogic` steps the bot off their line before they
bite. When the foe a fight was for is dead and an evoker is still out of reach, the fight ends, so the
bot takes its bow to the evoker instead of chasing it by hand. While an evoker lives its vexes count a quarter of any other
mob, and one in the bot's face does not call it off the evoker: more come as fast as they are killed.

### Totems

A totem of undying saves only a body that holds it as it dies. `TotemLogic` puts a carried one in the off hand when health
falls to what one heavy blow would take through the armor worn (at least four hearts), and brings the shield back once
health is two hearts over that. A totem somebody else put there stays. Between the waves of an arena match a bot walks to
the totems that evokers dropped within 32 blocks, unless a teammate is nearer.

### A crowd

With two or more melee mobs on it, a bot that carries a sword stops hopping for critical hits and fights the whole crowd
(`CrowdLogic`): it backs toward open ground, so they line up in front of it, and each time the sword is full it stands
still for a sweep that hits everything beside the target. It leaves this again when fewer than two are near. It does not
do so against players, in a hunt, while kiting or with a creeper close by. Sweeping Edge matters here: at level III each
other mob takes three quarters of the blow.

Mobs that walk as fast as a player runs, such as vindicators, are not shaken off by stepping back, and in a duel with one
the other walks up and hits. Against two or more of them (`PushPass`) a bot with a sword or axe hits the nearest at a
sprint, which throws it about three blocks back, runs from them all while the weapon charges, turns, and hits whoever is
nearest then. Not against players, with a creeper close by, in water, or too hungry to sprint.

Mobs that come side by side are the hard case: the one that was not hit is right behind as the run begins. So the bot runs
its first few steps on the ground and jumps once it is up to speed (`PushPass.hops`), since a hop keeps the pace it begins
with. After a blow struck in the air it turns its look back along the way it runs, or the rest of the hop would push it
toward the mobs. With the weapon charged it goes to meet them, but stops 4.5 blocks from one that comes on
(`PushPass.LET_COME`) and lets it walk into the blow: a body at a run slides on toward the ones beside it.

A long run leaves the slower ones behind, and a vindicator gives up at 12 blocks and stays there alive. So with one at its
heels, or with a spear two, the run bends round whoever is 8 blocks off or more, half a turn from straight away
(`PushPass.keeps`).

These runs can take the bot more than the usual 12 blocks (the threat radius) from a mob it is fighting. A mob that fights
hand to hand or with a bow and was near in a fight in the last 30 seconds therefore counts as a threat out to 22 blocks
(`Guard.FOUGHT_RANGE`), so the fight is not called over with one still coming. One that came up while the fight went on
counts too (`Defender.joined`). The `defense_end` event names up to three hostile mobs still around (`left`: type, distance,
in sight or not, fought or not), and so does the record of a combat trial.

## Food and potions

Before a fight, and between fights, `UsePicker` asks what the moment calls for. The first that applies
wins:

1. Put out a fire.
2. Cure an effect. Milk is kept for withering.
3. Heal at 10 health or less. With a foe within 6 blocks it is a splash on itself, a golden apple or a
   drink. Farther off it is a drink, and with none within 16 blocks it is food.
4. Eat at 6 food or less.
5. Throw a harmful potion that breaks at least 5 blocks from the bot and 4.5 from a friend, and that is
   worth it for the foes it reaches.
6. Drink a buff while the foes are near but at least 7 blocks off.
7. With more than two golden apples and no foe within 7 blocks, eat one before a crowd of five arrives, or at 14 health.
8. Eat to a full bar.

Whether there is time to eat with mobs about is judged by what their hits cost through the armor worn.

## Escaping

The bot walks away calmly from a single mob by day that is not pressing it. Otherwise it runs the
`escape` operation, which sprint-jumps and steers every tick away from every hostile around it, including
ones that appear on the way. It ends `clear` after 20 ticks with nothing within 16 blocks, or `cornered`, or
`timeout`. In a dead end the only safe step is the one towards the mob, so a body that has not got 2 blocks from where it
was in 40 ticks counts as cornered too. What the bot does then is in [COMPANION.md](COMPANION.md#self-defence).

**Water over its head.** A fight steers the body itself, so the runtime's own tread-water hold stands down while it runs.
The fight therefore keeps the body afloat (`FightSwim`): in water it cannot stand in with its head out it holds jump through
everything it does, shooting included, and where it would step at its target it swims there, or out onto a bank no higher
than the water's top cell. Not covered: a roof over the water, where rising does not reach air.

## Ordered fights

An `attack` job names exactly one of a player, a kind of mob, or the nearest hostile. It can also name a
weapon, which then decides the style, and say whether to start now or after the current job. It comes
from `/mcb attack`, the control API, the MCP tool or chat.

It ends `killed`, `lost`, `invulnerable`, `low_health` or cancelled, and reports the target, hits, damage
and critical hits.

- An ordered fight takes on mobs that self-defence would avoid.
- Attacking a player needs the operator, or a player named in the configuration. Self-defence never
  attacks a player, and a bot never targets itself.
- A boss is fought only when `BossPlan` has a plan for it, which today means the wither and the ender
  dragon. The bot keeps 16 blocks from a wither until it has finished building and its blast is over,
  shoots it down to half health, then fights it in melee, because arrows no longer hurt it. The dragon's
  end crystals go first, because they heal it: the bot walks to where each one can be shot from outside its
  blast (14 blocks), with a high arc where the pillar's rim stops every low one, and for the two behind iron bars it builds up to the cage, breaks one side open, comes
  down and shoots. Then it walks back to within 30 blocks of the island's middle, where the dragon circles and a
  knock does not end in the void, shoots the dragon while it flies, takes the sword to it while it is perched
  (from 10 blocks, where the head comes within reach; nearer, the head and wings throw it back),
  and leaves its breath by the shortest way. It heals before a climb it would not survive falling from. The caged crystals need a pickaxe and enough blocks to climb with; without
  them they are left.

In an arena match the job hunts every mob in the bounds. See
[the bot's hunt](ARENA_RUNTIME.md#the-bots-hunt).

## Fighting as a team

Bots of one team in an arena match agree on their foes without a word: `Squad` is a pure rule over the match
status, so every bot that reads the same status gets the same answer. It names no target. It weighs foes, and
the usual rules still apply, so an enemy in the bot's face always comes first. A team started with
`--solo TEAM` skips all of this, and an order (other than `kite`) overrules it.

- **Against players** the team calls one enemy: the one nearest the whole team, a hurt one before a healthy one.
  The call moves only to an enemy that is clearly better.
- **A mate at 10 health or less** with foes on it gets help from the nearest healthy mate. A bot checks this every
  half second while it fights and breaks its fight off once for that mate.
- **In a raid** a foe a mate is fighting counts as 1.8 times as far, so the team spreads out (`spread`, the default).
  With roles, the vanguard prefers vindicators, ravagers and anything beside a mate; the strikers share one
  evoker or witch; the medic throws healing at a mate at 12 or less within 5 blocks, regeneration at one at 16 or
  less, and runs to a hurt one within 24. It keeps two healing splashes for itself.
- **Hunting a player** the bots come from different sides, see
  [TEAM_COORDINATION.md](TEAM_COORDINATION.md#hunting-a-player-as-a-pack).
- `stack` and `kite` (strategies set through `team_note`) make foes far from the leader count as twice as far. They do not hold
  the bots near the leader: that leash cost the old Python squad its tempo and was not ported.

## Chains against single moves

`COMBAT_LIFT=chains-*` of `scripts/check-combat-lifts.py` fights the same foe from 18 blocks with the same kit, ten times with each plan,
turn about. `scripts/check-wind-mace.py --weapon mace,iron_sword` does the same bot against bot, every round from another distance
and with the other bot ordered first in half of them. December 29, 2026, iron armor (runs `20261230T010549450077Z`,
`20261230T010914616144Z`, `20261230T011943655615Z`, `20261230T012554804474Z`, `wind-mace/20261230T014230Z`):

| Foe | Sword | Wind jump, smash, sword | Rocket climb, dive, smash |
|---|---|---|---|
| Vindicator, plain mace | **10 of 10, 82 ticks**, 0 health lost | 10 of 10, 91 ticks, 0 | 10 of 10, 118 ticks, 0 |
| Ravager, plain mace (two runs) | **20 of 20, 211 ticks, 1.5** | 18 of 20, 185 ticks, 8.1 | 18 of 20, 202 ticks, 7.7 |
| Ravager, Density IV and Wind Burst II | 10 of 10, 201 ticks, 1.5 | **10 of 10, 121 ticks, 0** | 10 of 10, 117 ticks, 4.6 |
| Bot with sword and shield, Density IV and Wind Burst II | 5 of 10, 4.8 s | **9 of 10, 2.7 s** | |

- A blow the foe survives sets the body down beside it, inside its reach. A Wind Burst mace throws it up again, which is why it takes no hit.
- After its own blow the target takes no lesser one for ten ticks. A body that is down before then takes the melee weapon in the
  air and backs off (`SmashLogic.decide`).
- Left to choose against a bot, the attacker opened with the mace every time and won 9 of 10 (Wind Burst) and 10 of 10 (plain).
- A pearl or a lunge into the elytra is not built. A pearl covers at most 1.4 blocks a tick, costs 5 health and sets the body down standing,
  so there is no speed left for the wings to use, and the flight's own rocket takeoff costs no health.

## Ghasts

- **Whatever the bot is doing, a fireball that comes within its reach is hit back** (`Fireballs`, `DeflectLogic`): on a bridge as in a fight. A hit
  fireball flies the way the one who hit it looks, straight and at about 1.9 blocks a tick in the end, and kills a ghast in one blow. So for that one
  tick the bot looks at where the ghast will be, led by the flight time, and swings. When that look misses the fireball it goes back the way it came, or just away.
- **A bot without a bow or trident** stands where the ghast sees it and waits for the next one (style `deflect`); a bare hand will do. A ghast out of
  sight for five seconds ends the fight.
- Each one is a `fireball_sent_back` event: from whom, from how far, and whether it turned.
- A ghast counts as a threat however high it hangs, out to 30 blocks with a bow and the usual radius without.

## Blazes

- A blaze shoots from as far as 48 blocks. One that is after a player (trait `angry`) is a threat out to 32, as far as a fight reaches, and a bot without a
  bow goes for it with the sword. Before, a bot 28 blocks off stood still and burned. One that is after nobody counts from 12 blocks, like the rest.

## Piglins

- Piglins, zombified piglins and endermen are left be. One that is after a player, the bot itself or somebody near it (`Hostiles.WHEN_ANGRY`, trait `angry`) is a threat like any other.
- In the Nether a bot that carries gold armor wears one piece of it, the one that costs the least armor, and piglins let it be. Out of the Nether it
  wears its best again (`GearLogic.plan`, `GearWatch.DIMENSION`). Opening a chest or digging gold beside piglins still angers them.

## Measuring a fight
`scripts/combat-trial.py` runs one weapon against one target over and over on a test server and writes the
result to `results/companion/trials/<stamp>.json`: win rate, time to kill, damage taken and critical hits.
The operation under it is `trial`, in [BODY_ACTION_OPS.md](BODY_ACTION_OPS.md), and only an operator can
call it. A plain trial refuses bosses.

`scripts/check-wind-mace.py` measures the wind-charge launch into a mace smash, bot against bot, on a server of
its own (26.4.1, iron armor, flat ground). "Before" is December 29, 2026, "after" December 30, with the launch in the run,
the shield rule and the clock below:

| Target | First launch hits before, plain and enchanted mace | After | Kills after |
|---|---|---|---|
| Stands still | 14 of 14, 14 of 14 | 6 of 6, 6 of 6 | 6 of 6, 6 of 6 |
| Fights back, sword and shield | 28 of 28, 28 of 28 | 12 of 12, 11 of 12 (one never launched) | 12 of 12, 11 of 12 |
| Runs away | 0 of 22, 0 of 22 | 14 of 15, 12 of 15 | 14 of 15, 13 of 15 |
| Holds its shield up, an axe in the pack | not run | 6 of 6, 6 of 6 | 6 of 6, 6 of 6 |
| Holds its shield up, no axe | 0 of 10, 0 of 10 (all blocked) | no launch, no charge spent | 0 of 6, 0 of 6 |

- **A runner** (`WindLogic.Course`, `WindLogic.lead`). A launch from a stand goes straight up and comes down behind it. At one
  that runs off or past, the body forecasts where each launch lands and throws the charge in the run, which carries it 10
  blocks on and 8.6 up; it steers at the runner on the way down. When none would reach, it keeps the charge and runs on. One
  that fled and stops for a moment is followed until it goes on, since most misses were launches at a pause at a corner.
- **A raised shield** stops a smash as it stops any blow, so none is launched at one that faces the body
  (`ShieldLogic.stops`). An axe, if carried, takes the shield down for five seconds, and the smash goes then. With no axe the
  melee weapon fights on, and a shield that never comes down is not beaten: nobody walks round behind it yet.
- **The clock** of a fight (60 ticks against a player) waits once the charge has gone, until the body is down
  (`WindLogic.lifted`), as it does for a dive. In 44 arena matches before, 7 of 97 launches were cut off in the air; after, 9
  launches of these duels ran past the look and all 9 hit. Falling into water ends the fall.

The enchanted mace (Density IV, Wind Burst II) is launched from a stand at one that does not run, 6 blocks up and not 12:
against a fighter the blow comes after 3.1 blocks of fall, less than the 3.57 `Tactics.smash` prices, and leaves it 2.5
health. No miss cost any health on the flat. `smash_log` reads `dealt` 0 for a blow that kills a bot, which is back with
full health at once.

A combat change is compared with the same trials before and after. A result from one fight is not
evidence, because the game's rolls differ each time.
