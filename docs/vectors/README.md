# ZC/1 测试向量

- `generate.mjs`：**独立参考实现**，用 Node 的 `node:crypto`（OpenSSL 绑定）按 `docs/PROTOCOL.md` 复算全部字节，写入 `packages/android/core/crypto/src/test/resources/zc1.json`。
- `zc1.json`：被执行 `./gradlew :core:crypto:test` 的 `Zc1VectorsTest` 逐项比对。

## 为什么要有它

Kotlin 端与协议文档之间没有共享代码，只靠"照着文档写一遍"无法证明正确。用另一套实现独立算出同一组字节，是唯一可信的判据。

## 规则

1. **协议改了就重新生成**，并在同一个提交里更新 `PROTOCOL.md`、`generate.mjs`、Kotlin 实现与 `zc1.json`。
2. **不允许为了让测试通过而反向修改 `zc1.json`**。测试失败先查实现，再查文档，最后才怀疑向量。
3. 向量包含随机生成的密钥对，重新生成会让整份文件变化，这属正常现象；测试只校验"两套实现算得一样"，不依赖固定值。

## 用法

```bash
node docs/vectors/generate.mjs
cd packages/android && ./gradlew :core:crypto:test
```
