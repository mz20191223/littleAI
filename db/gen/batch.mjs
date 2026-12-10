// db/gen/batch.mjs —— 按组批量生成并导入
// 用法：node db/gen/batch.mjs <组文件名> [--check]
//   组文件导出 { group, items: [ {key, symptom, symptomId, dept, dims, syndromes, questions} ] }
// 每跑一个症状都重导一次指征基线，保证编号顺序发放、不撞号
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { build, reloadBaseline } from './g.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '../..');
const MYSQL = 'D:/mysql/install/bin/mysql.exe';
const ARGS = ['--default-character-set=utf8mb4', '-uai_inquiry', '-pai_inquiry_2026', 'ai_inquiry'];

export function dump(sql) {
  return execFileSync(MYSQL, [...ARGS, '-N', '-B', '-e', sql], { cwd: ROOT, maxBuffer: 1 << 26 }).toString();
}
export function runSql(text) {
  try {
    execFileSync(MYSQL, ARGS, { cwd: ROOT, input: Buffer.from(text, 'utf8'), stdio: ['pipe', 'pipe', 'pipe'], maxBuffer: 1 << 26 });
    return '';
  } catch (e) {
    return (e.stdout || '').toString() + (e.stderr || '').toString();
  }
}

const key = process.argv[2];
const checkOnly = process.argv.includes('--check');
if (!key) {
  console.log('用法: node db/gen/batch.mjs <组文件名>');
  process.exit(1);
}

const mod = (await import(pathToFileURL(path.join(__dirname, key + '.mjs')).href)).default;
const items = mod.items || [mod];
console.log(`▶ 组「${mod.group || key}」共 ${items.length} 个症状`);

let ok = 0;
for (const it of items) {
  // 1) 重导指征基线
  const dumpTxt = dump("SELECT code, content, content_normalized, collectability, evidence_level, IFNULL(source_text,'NULL') FROM zd ORDER BY sort,id;");
  const rows = dumpTxt.trim().split(/\r?\n/).filter(Boolean).map((l) => l.split('\t'));
  const zds = rows.map((r) => ({ code: r[0], content: r[1], n: r[2], collect: r[3], ev: r[4], src: r[5] === 'NULL' ? null : r[5] }));
  const maxSeq = zds.reduce((m, z) => Math.max(m, parseInt(z.code.slice(3), 10)), 0);
  fs.writeFileSync(path.join(__dirname, 'existing.json'), JSON.stringify({ maxSeq, zds }, null, 1));
  reloadBaseline();

  // 2) 生成
  const r = build(it);
  if (r.errs) {
    console.error(`✗ ${it.key}（${it.symptom}）校验未通过：\n - ` + r.errs.join('\n - '));
    process.exit(1);
  }
  const out = path.join(ROOT, 'db', `${it.key}.sql`);
  fs.writeFileSync(out, r.sql);
  if (checkOnly) {
    console.log(`  ✓ ${it.key} ${it.symptom}｜边 ${r.stats.edges}｜新指征 ${r.stats.zdNew}｜问句 ${r.stats.questions}｜选项 ${r.stats.options}`);
    ok++;
    continue;
  }

  // 3) 导入
  const res = runSql(r.sql);
  if (/ERROR/i.test(res)) {
    console.error(`✗ ${it.key}（${it.symptom}）导入报错：\n${res.split('\n').slice(0, 4).join('\n')}`);
    process.exit(1);
  }
  console.log(`  ✓ ${it.key} ${it.symptom}｜边 ${r.stats.edges}｜新指征 ${r.stats.zdNew}（${r.stats.zdStart || '-'} 起）｜问句 ${r.stats.questions}｜选项 ${r.stats.options}`);
  ok++;
}
console.log(`完成 ${ok}/${items.length}`);
