// db/gen/g.mjs —— 症状全链路配置 → SQL 生成器
// 用法：node db/gen/g.mjs <数据文件>        （不带扩展名，如 sleep）
//       node db/gen/g.mjs <数据文件> --check（只校验不落盘）
//
// 数据文件格式见 db/gen/_template.mjs
// 规则：
//   1. 指征按 content 去标点后的字符串做唯一键，已存在则复用、不重复建号
//   2. 新指征从 existing.json 里的 maxSeq+1 起顺延发号
//   3. 选项 code = o<question_id>_<序号>，由 SQL 运行时 CONCAT 生成
//   4. 一条选项只允许落一条指征；落两条视为合并了鉴别词，直接报错
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '../..');

// ---------- 规范化：与库里 content_normalized 同规则（去逗号句号顿号空格，保留括号）----------
export function norm(s) {
  return String(s).replace(/[，、。；：,.;:\s·]/g, '');
}

// ---------- 同义词表：同义不同字一律复用已有 ID，不重复建号 ----------
const SYN = JSON.parse(fs.readFileSync(path.join(__dirname, 'synonym.json'), 'utf8'));

// ---------- 载入已有指征（每跑一个症状都要重载，发号只能顺序来）----------
let zdMap = new Map(); // normalized -> { code, content, collect, ev, src }
let seq = 0;

export function reloadBaseline() {
  const existing = JSON.parse(fs.readFileSync(path.join(__dirname, 'existing.json'), 'utf8'));
  zdMap = new Map();
  existing.zds.forEach((z) => zdMap.set(z.n, z));
  seq = existing.maxSeq;
}
reloadBaseline();

const q = (s) => "'" + String(s).replace(/'/g, "''") + "'";

export function build(data) {
  const errs = [];
  const newZds = [];
  const seen = new Set();

  // 收集并登记指征
  function touchZd(content, collect, src) {
    if (content.startsWith('@ZD-')) {
      const c = content.slice(1);
      if (![...zdMap.values()].some((z) => z.code === c)) errs.push(`引用了不存在的指征 ${c}（${content}）`);
      return c; // 显式复用已有编号
    }
    if (SYN[content]) return SYN[content].replace(/^@/, '');
    if (SYN[norm(content)]) return SYN[norm(content)].replace(/^@/, '');
    const n = norm(content);
    if (zdMap.has(n)) return zdMap.get(n).code;
    let hit = newZds.find((x) => x.n === n);
    if (hit) return hit.code;
    const code = 'ZD-' + String(++seq).padStart(4, '0');
    newZds.push({ n, code, content, collect: collect || '患者可答', ev: 'A', src });
    zdMap.set(n, { code, n, content, collect: collect || '患者可答' });
    return code;
  }

  // 1) 证型：新建的挑出来
  const synNew = (data.syndromes || []).filter((s) => s.isNew);
  const synAll = data.syndromes || [];

  // 2) 边
  const edges = [];
  synAll.forEach((sy) => {
    (sy.zds || []).forEach((z, i) => {
      if (!Array.isArray(z) || z.length < 2) { errs.push(`证型 ${sy.code} 的指征格式不对：${JSON.stringify(z)}`); return; }
      const [role, content, src, collect] = z;
      if (!['主要指征', '次要指征', '反证'].includes(role)) errs.push(`证型 ${sy.code} 的 role 非法：${role}`);
      edges.push({ synCode: sy.code, zd: touchZd(content, collect, src), role, sort: (i + 1) * 10 });
    });
  });

  // 3) 问句与选项
  const qs = data.questions || [];
  qs.forEach((qq, qi) => {
    if (!qq.text || !qq.opts || !qq.opts.length) errs.push(`第 ${qi + 1} 条问句缺文案或选项`);
    const labels = new Set();
    qq._codes = qq.opts.map((o, oi) => {
      const [label, zd, collect] = o;
      if (!label) errs.push(`问句「${qq.text}」第 ${oi + 1} 个选项缺文案`);
      if (labels.has(label)) errs.push(`问句「${qq.text}」选项文案重复：${label}`);
      labels.add(label);
      if (!zd) return null;
      return touchZd(zd, collect, `《中医内科学》${data.symptom}·选项来源：${label}`);
    });
    // 至少要有「说不好 / 都没有」这类弃权项
    const last = qq.opts[qq.opts.length - 1];
    if (last && last[1]) errs.push(`问句「${qq.text}」最后一条应是弃权项（不指指征），实际指向 ${last[1]}`);
  });

  if (errs.length) return { errs };

  // ---------- 拼 SQL ----------
  const L = [];
  const sy = data.symptom;
  L.push('-- ============================================================');
  L.push(`-- ${sy} 全链路配置（自动生成，勿手改；改 db/gen/${data.key}.mjs 后重新生成）`);
  L.push(`-- 症状 symptom_id=${data.symptomId || '-'}｜维度 ${(data.dims || []).map((d) => d[0]).join(' → ') || '（仅证型库）'}`);
  L.push(`-- 证型 ${synAll.length} 个｜边 ${edges.length} 条｜新建指征 ${newZds.length} 条｜问句 ${qs.length} 条｜选项 ${qs.reduce((a, b) => a + b.opts.length, 0)} 条`);
  L.push('-- ============================================================');
  L.push('SET NAMES utf8mb4;');
  L.push('START TRANSACTION;');
  if (data.symptomId) {
    L.push('-- 幂等：重跑时先清掉该症状已有的维度/问句/选项（本文件是该症状的唯一真源）');
    L.push(`DELETE FROM symptom_option WHERE symptom_id=${data.symptomId};`);
    L.push(`DELETE FROM question WHERE symptom_id=${data.symptomId};`);
    L.push(`DELETE FROM symptom_dim WHERE symptom_id=${data.symptomId};`);
  }

  if (synNew.length) {
    L.push('-- ---------- 一、新建证型（重复跑只更新名称与治法，不重复建）----------');
    L.push('INSERT INTO syndrome (code, name, treatment, sort, status) VALUES');
    L.push(synNew.map((s) => `(${q(s.code)},${q(s.name)},${q(s.treatment || '')},${s.sort || 9000},1)`).join(',\n'));
    L.push('ON DUPLICATE KEY UPDATE name=VALUES(name), treatment=VALUES(treatment);');
  }
  const synUpd = synAll.filter((s) => !s.isNew && s.treatment);
  if (synUpd.length) {
    L.push('-- 复用证型：只补治法，不动其它字段');
    synUpd.forEach((s) => L.push(`UPDATE syndrome SET treatment=${q(s.treatment)} WHERE code=${q(s.code)} AND (treatment='' OR treatment IS NULL);`));
  }

  if (newZds.length) {
    L.push('-- ---------- 二、新建指征 ----------');
    L.push('INSERT INTO zd (code, content, content_normalized, collectability, evidence_level, source_text, sort, status) VALUES');
    L.push(newZds.map((z) => `(${q(z.code)},${q(z.content)},${q(z.n)},${q(z.collect)},${q(z.ev)},${z.src ? q(z.src) : 'NULL'},${parseInt(z.code.slice(3), 10)},1)`).join(',\n') + ';');
  }

  if (edges.length) {
    L.push('-- ---------- 三、证型-指征关系边（role 是边属性，不扣分）----------');
    L.push('-- 先删掉本文件声明过的边再重插：role 可能从「次要」调成「主要」，光靠 NOT EXISTS 跳不过去');
    L.push('DELETE e FROM syndrome_zd e JOIN syndrome s ON s.id=e.syndrome_id JOIN zd z ON z.id=e.zd_id WHERE (s.code,z.code) IN');
    L.push('(' + edges.map((e) => `(${q(e.synCode)},${q(e.zd)})`).join(',') + ');');
    L.push('INSERT INTO syndrome_zd (syndrome_id, zd_id, role, sort, status)');
    L.push('SELECT v.sid, v.zid, v.role, v.sort, 1 FROM (');
    L.push(edges.map((e) => `SELECT (SELECT id FROM syndrome WHERE code=${q(e.synCode)}) sid, (SELECT id FROM zd WHERE code=${q(e.zd)}) zid, ${q(e.role)} role, ${e.sort} sort`).join('\nUNION ALL\n'));
    L.push(') v;');
  }

  const dims = data.dims || [];
  if (dims.length) {
    L.push('-- ---------- 四、维度关联（顺序即问诊顺序）----------');
    L.push('INSERT INTO symptom_dim (symptom_id, dimension_id, sort, status) VALUES');
    L.push(dims.map(([name, dimId], i) => `(${data.symptomId}, ${dimId}, ${(i + 1) * 10}, 1)`).join(',\n') + ';');
  }

  const dimIdOf = Object.fromEntries(dims.map(([name, id]) => [name, id]));
  qs.forEach((qq, i) => {
    const did = dimIdOf[qq.dim];
    if (!did) { errs.push(`问句「${qq.text}」的维度「${qq.dim}」不在 dims 里`); return; }
    L.push(`INSERT INTO question (dimension_id, symptom_id, content, sort, status) VALUES (${did}, ${data.symptomId}, ${q(qq.text)}, ${900 + i * 10}, 1);`);
    L.push(`SET @q${i + 1} = LAST_INSERT_ID();`);
  });

  L.push('-- ---------- 六、选项（口语直译，一条选项只落一条指征）----------');
  qs.forEach((qq, i) => {
    const rows = qq.opts.map((o, oi) => {
      const [label] = o;
      const code = qq._codes[oi];
      return `(@q${i + 1},${data.symptomId},CONCAT('o',@q${i + 1},'_${oi + 1}'),${q(label)},${code ? q(code) : 'NULL'},${(oi + 1) * 10},1)`;
    });
    L.push(`-- ${qq.dim}｜${qq.text}`);
    L.push('INSERT INTO symptom_option (question_id, symptom_id, code, label, zd_code, sort, status) VALUES');
    L.push(rows.join(',\n') + ';');
  });

  if (data.dept && synAll.length) {
    L.push('-- ---------- 七、证型科室（患者端「建议就诊」就取这个字段）----------');
    L.push('-- 只补空科室：一个证型被多个症状共用时，谁先配谁定科室，后跑的不许覆盖');
    L.push('INSERT INTO syndrome_disease (syndrome_id, disease_id, disease_text, department, status)');
    L.push(`SELECT s.id, 0, '', ${q(data.dept)}, 1 FROM syndrome s WHERE s.code IN (${synAll.map((s) => q(s.code)).join(',')})`);
    L.push(`AND NOT EXISTS (SELECT 1 FROM syndrome_disease d WHERE d.syndrome_id=s.id AND d.status=1 AND d.department IS NOT NULL AND d.department<>'');`);
  }

  L.push('COMMIT;');
  if (errs.length) return { errs };
  return { sql: L.join('\n'), stats: { edges: edges.length, zdNew: newZds.length, questions: qs.length, options: qs.reduce((a, b) => a + b.opts.length, 0), zdStart: newZds[0]?.code } };
}

// ---------- CLI ----------
if (process.argv[1] && process.argv[1].endsWith('g.mjs')) {
  const key = process.argv[2];
  if (!key) { console.log('用法: node db/gen/g.mjs <数据文件名>'); process.exit(1); }
  const mod = await import(pathToFileURL(path.join(__dirname, key + '.mjs')).href);
  const r = build(mod.default);
  if (r.errs) { console.error('✗ 校验未通过：\n - ' + r.errs.join('\n - ')); process.exit(1); }
  const out = path.join(ROOT, 'db', `${key}.sql`);
  fs.writeFileSync(out, r.sql);
  console.log(`✓ ${out}`);
  console.log(`  边 ${r.stats.edges}｜新建指征 ${r.stats.zdNew}（${r.stats.zdStart} 起）｜问句 ${r.stats.questions}｜选项 ${r.stats.options}`);
}
