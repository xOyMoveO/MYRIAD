#!/usr/bin/env node
/**
 * Extracts and verifies the exact simulation & three-tier AI engine embedded inside index.html.
 * Zero external dependencies — run with: node prototypes/ai-encounter-blind-test/verify_sim.mjs
 */
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const htmlPath = path.join(__dirname, 'index.html');
const html = fs.readFileSync(htmlPath, 'utf8');

const startTag = '// === MYRIAD_SIM_ENGINE_START ===';
const endTag = '// === MYRIAD_SIM_ENGINE_END ===';
const sIdx = html.indexOf(startTag);
const eIdx = html.indexOf(endTag);
if (sIdx < 0 || eIdx < 0 || eIdx <= sIdx) {
  console.error('ERROR: Could not locate MYRIAD_SIM_ENGINE markers inside index.html');
  process.exit(1);
}

const engineCode = html.slice(sIdx, eIdx + endTag.length);
const sandbox = { globalThis: {}, console, Math, JSON, Object, Array, Set, Number, String, Error };
sandbox.globalThis = sandbox;
vm.runInNewContext(engineCode, sandbox, { filename: 'index.html#myriad-sim-engine' });

const SIM = sandbox.MyriadEncounterSim;
if (!SIM) {
  console.error('ERROR: MyriadEncounterSim did not export');
  process.exit(1);
}

console.log(`Loaded MyriadEncounterSim v${SIM.VERSION} (baseline ${SIM.BASELINE_COMMIT})`);

let failed = 0;
function assert(cond, label, detail = '') {
  if (cond) {
    console.log(`  [PASS] ${label}${detail ? ' — ' + detail : ''}`);
  } else {
    failed++;
    console.error(`  [FAIL] ${label}${detail ? ' — ' + detail : ''}`);
  }
}

// 1. Run built-in 6 anti-cheat & determinism audits across 10 different seeds
console.log('\n=== A. 10-Seed Anti-Cheat & Determinism Matrix ===');
const seeds = [20260353, 1001, 2002, 3003, 4004, 5005, 6006, 7007, 8008, 9009];
for (const seed of seeds) {
  const res = SIM.runAuditSuite(seed);
  const bad = res.filter((r) => !r.pass);
  assert(bad.length === 0, `Seed ${seed}: all ${res.length} audits pass`, bad.map((b) => `${b.id}: ${b.detail}`).join(' | '));
}

// Print verbose audit summary for default seed
console.log('\n=== B. Detailed Audit Report (Seed 20260353) ===');
for (const r of SIM.runAuditSuite(20260353)) {
  console.log(`  [${r.pass ? 'PASS' : 'FAIL'}] ${r.name}\n         ${r.detail}`);
}

// 2. Inspect three-tier behavioral differentiation across all 3 scenarios
console.log('\n=== C. Three-Tier Behavioral Gradient Report (Seed 20260353) ===');

function reportScenario(title, scenarioId, variantId, presetId) {
  console.log(`\n--- ${title} (${scenarioId}/${variantId}, preset=${presetId}) ---`);
  const frames = SIM.PRESET_META[presetId].build(SIM.SCENARIOS[scenarioId].durationTicks, 0);
  const runs = {};
  for (const tier of ['easy', 'normal', 'hard']) {
    const r = SIM.runSimulation({ scenarioId, variantId, tierId: tier, seed: 20260353, humanFrames: frames });
    runs[tier] = r;
    const s = r.summary;
    const tm = r.timing;
    console.log(`  [${tier.padEnd(6)}] 线索→判断=${tm.cueToDecisionTicks ?? '-'}t, 判断→动作=${tm.decisionToActionTicks ?? '-'}t, 动作→生效=${tm.actionToEffectTicks ?? '-'}t | cxHP=${s.chixiaoFinalHp} hzHP=${s.hanzeFinalHp}`);
    if (scenarioId === 'dodge_icicles') {
      const shotStr = s.shots.slice(0, 3).map((x) => `#${x.shotIndex}(t=${x.fireTick},yaw=${x.yawDeg}°,err=${x.aimErrDeg}°,${x.outcome},minD=${x.missMinDist})`).join(' | ');
      console.log(`           shots: ${shotStr || 'none'}`);
    } else if (scenarioId === 'tower_dive') {
      console.log(`           maxDepth=${s.maxDepthInTower}b, enter=${s.enteredTowerTick}, exit=${s.exitedTowerTick}, retreatDec=${s.firstRetreatDecisionTick}, towerHits=${s.towerHits.length}, osc=${s.oscillations}, reason=${s.abortReason || '追击到底'}`);
    } else if (scenarioId === 'peel_ally') {
      const wStr = s.wallEvents.map((w) => `t=${w.tick}[${w.category}] intercept=${w.interceptedDash} q3Shatter=${w.shatteredByQ3Tick ?? 'no'}`).join('; ');
      console.log(`           switch=${s.firstSwitchToDiverTick}, switches=${s.targetSwitches}, walls=[${wStr || 'none'}], lxHit=${s.luoxiaHit}, lxPulled=${s.luoxiaPulled}, lxEsc=${s.luoxiaEscapedTick}, lxHP=${s.luoxiaFinalHp}`);
    }
  }
  return runs;
}

const sc1Turn = reportScenario('场景① 首枚离手第 1 刻折返', 'dodge_icicles', 'a_synced_shot1', 'dodge_turn_t1');
const sc1Double = reportScenario('场景① 二次变向（骗困难第 3 枚）', 'dodge_icicles', 'a_synced_shot1', 'dodge_double_feint');
const sc1Brush = reportScenario('场景① 拐角进草急停', 'dodge_icicles', 'c_corner_brush', 'brush_stop');

const sc2Minion = reportScenario('场景② 基准有兵健康', 'tower_dive', 'a_minion_healthy', 'tower_pause_then_deep');
const sc2LowHp = reportScenario('场景② 无兵 + 寒泽低血', 'tower_dive', 'c_low_hp', 'tower_retreat_deep');
const sc2Reinf = reportScenario('场景② 敌方增援露面', 'tower_dive', 'd_reinforce', 'tower_pause_then_deep');

const sc3Dive = reportScenario('场景③ 残血落霞被追魂踏突进', 'peel_ally', 'a_dive_now', 'peel_dash_t12');
const sc3Feint = reportScenario('场景③ 假压后撤骗墙', 'peel_ally', 'b_feint_retreat', 'peel_feint_t12');
const sc3Healthy = reportScenario('场景③ 落霞健康安全对照', 'peel_ally', 'c_healthy_ally', 'peel_dash_t12');

// Sanity assertions on behavioral gradients
console.log('\n=== D. Behavioral Gradient Sanity Checks ===');
assert(sc1Turn.hard.timing.cueToDecisionTicks < sc1Turn.easy.timing.cueToDecisionTicks,
  '场景① 困难档反应快于简单档', `hard=${sc1Turn.hard.timing.cueToDecisionTicks}t vs easy=${sc1Turn.easy.timing.cueToDecisionTicks}t`);
assert(sc1Turn.hard.summary.shots[2]?.yawDeg !== sc1Turn.easy.summary.shots[2]?.yawDeg,
  '场景① 第 3 枚冰锥朝向在简单与困难间产生可观察差异');
assert(sc2LowHp.easy.summary.maxDepthInTower >= sc2LowHp.hard.summary.maxDepthInTower,
  '场景② 低血无兵时简单档比困难档更贪进塔圈', `easy=${sc2LowHp.easy.summary.maxDepthInTower}b vs hard=${sc2LowHp.hard.summary.maxDepthInTower}b`);
assert(sc2LowHp.hard.summary.oscillations <= 1 && sc2LowHp.normal.summary.oscillations <= 1,
  '场景② 撤退后保持意图稳定，无原地高频抽搐');
assert(sc3Dive.hard.summary.wallEvents.length >= 1 && sc3Dive.normal.summary.wallEvents.length >= 1,
  '场景③ 普通与困难档均会立墙救残血落霞');
assert(sc3Healthy.hard.summary.wallEvents.length === 0 && sc3Healthy.normal.summary.wallEvents.length === 0,
  '场景③ 落霞健康安全时不会乱交保命冰墙');
assert(sc3Feint.hard.summary.wallEvents.some((w) => w.category === '被骗空墙'),
  '场景③ 困难档提前封路可被假压后撤骗出空墙（提供可复现反制点）');

// Check HTML syntax of UI script as well (parse via vm.Script without executing DOM)
console.log('\n=== E. UI Script Syntax Verification ===');
const uiMatch = html.match(/<script id="myriad-ui-app">([\s\S]*?)<\/script>/);
assert(!!uiMatch, 'Located #myriad-ui-app script block');
if (uiMatch) {
  try {
    new vm.Script(uiMatch[1], { filename: 'index.html#myriad-ui-app' });
    assert(true, 'UI script parses cleanly with zero syntax errors');
  } catch (err) {
    assert(false, 'UI script syntax error', err.message);
  }
}

console.log(`\nSummary: ${failed === 0 ? 'ALL CHECKS PASSED' : `${failed} CHECK(S) FAILED`}`);
process.exit(failed === 0 ? 0 : 1);
