#!/usr/bin/env node
// 生成 update.json：发布资产里的静态更新清单。
//
// 客户端读取的是固定地址上的 update.json（默认
// https://github.com/<owner>/<repo>/releases/latest/download/update.json），
// 这是 CDN 上的静态文件，不调用任何版本查询 API。
//
// 用法（发布工作流里调用）：
//   node tools/write-update-manifest.mjs \
//     --out update.json --version 0.5.5 --code 25 --tag v0.5.5 \
//     --apk zchat-0.5.5.apk --repo owner/repo \
//     --changelog ../../CHANGELOG.md --notes-out release-notes.md
//
// 更新说明直接取自 CHANGELOG.md：优先 `## [android-v<version>]`，兼容旧的
// `## [<version>]`；找不到则失败，保证发的说明和 CHANGELOG 一致。
// `--notes-out` 可以把同一段说明写给 GitHub Release 正文。
// 自建分发时用 --apk-url / --page-url 覆盖生成的地址；--notes 可手工覆盖说明。

import { createHash } from 'node:crypto'
import { readFileSync, statSync, writeFileSync } from 'node:fs'
import { basename } from 'node:path'

function arg(name) {
  const index = process.argv.indexOf(`--${name}`)
  return index < 0 ? undefined : process.argv[index + 1]
}

function required(name) {
  const value = arg(name)
  if (!value) {
    console.error(`缺少必需参数 --${name}`)
    process.exit(1)
  }
  return value
}

const out = required('out')
const version = required('version')
const tag = required('tag')
const apk = required('apk')
const repo = arg('repo')
const code = arg('code') ?? '0'
const notesFile = arg('notes')
const changelogFile = arg('changelog')

if (!/^\d+\.\d+\.\d+$/.test(version)) {
  console.error(`versionName 必须是语义化版本，收到：${version}`)
  process.exit(1)
}

const bytes = readFileSync(apk)
const sha256 = createHash('sha256').update(bytes).digest('hex')
const size = statSync(apk).size
const fileName = basename(apk)

// apkUrl 必须钉到本 tag，不能用 releases/latest/download/：
// 否则用户点「下载 0.5.5」时可能拿到 0.5.6。
const apkUrl =
  arg('apk-url') ??
  (repo ? `https://github.com/${repo}/releases/download/${tag}/${fileName}` : '')
const pageUrl =
  arg('page-url') ?? (repo ? `https://github.com/${repo}/releases/tag/${tag}` : '')

if (!apkUrl.startsWith('https://')) {
  console.error(`apkUrl 必须是 https://，当前为 ${apkUrl || '(空)'}；用 --apk-url 指定`)
  process.exit(1)
}

const notes = notesFile
  ? readFileSync(notesFile, 'utf8').trim()
  : changelogFile
    ? changelogNotes(changelogFile, version, tag)
    : ''
const notesOut = arg('notes-out')
if (notesOut) writeFileSync(notesOut, `${notes}\n`, 'utf8')

const manifest = {
  versionName: version,
  versionCode: Number.parseInt(code, 10) || 0,
  tag,
  title: `ZeroChat ${version}`,
  notes,
  pageUrl,
  apkUrl,
  apkSize: size,
  apkSha256: sha256,
}

writeFileSync(out, `${JSON.stringify(manifest, null, 2)}\n`, 'utf8')
console.log(
  `写入 ${out}：${version}（code=${manifest.versionCode}，${size} 字节，sha256=${sha256.slice(0, 12)}…）`,
)

/**
 * 从 CHANGELOG 里取当前版本的说明：优先组件 tag（`## [android-v0.5.6]`），
 * 兼容旧的版本号段落（`## [0.5.6]`）。两者都没有则失败，保证更新说明和
 * CHANGELOG 一致。
 */
function changelogNotes(path, version, tag) {
  const lines = readFileSync(path, 'utf8').split(/\r?\n/)
  const heading = (label) => new RegExp(`^## \\[${label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\]`)
  let label = tag
  let start = lines.findIndex((line) => heading(label).test(line))
  if (start < 0) {
    label = version
    start = lines.findIndex((line) => heading(label).test(line))
  }
  if (start < 0) {
    console.error(`CHANGELOG 中没有找到 ## [${tag}] 或 ## [${version}]：${path}`)
    process.exit(1)
  }
  const body = []
  for (let i = start + 1; i < lines.length; i += 1) {
    if (/^## \[/.test(lines[i])) break
    body.push(lines[i])
  }
  const notes = body.join('\n').trim()
  if (!notes) {
    console.error(`CHANGELOG 的 ## [${label}] 为空：${path}`)
    process.exit(1)
  }
  console.log(`更新说明取自 CHANGELOG 的 ## [${label}]`)
  return notes
}
