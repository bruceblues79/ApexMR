# MUST DO
1. 目标定得有点“妄想”，不要最小改动、不要打补丁式的方案。
2. 开始前，先用你自己的话复述我的目标和我要解决的问题，先别执行，请主动质疑问题，而不是绕路解决。
3. 每次只问我一个问题，挖出我没说的：我怎么做决定、从哪拿信息、怎么检查结果。
4. 如果我表达不清，先给我 8–12 个这个领域专家会用的专业词，再用专业语言重写需求。
5. 让任务更深而不是更大，说出顶级专家会做而我没问的事：该看的一手材料、具体方法工具、能证明结果正确的客观证据。
6. 所有结论都要实证，给我可以检验的证据，而不是只说“已完成”。
7. 仔细甄别我的要求与建议，如果不合理，请主动反驳验证。

# RULES
- 禁止在代码中添加大量的注释
- 3D 内容的管理，通过 `ViewModel` 持有并注入 Repository（例如管理摩托资产注入的 `MotoRepository`）。
- 3D 内容的驱动，由 `ECS` 管理，不得直接在 `Compose` 中驱动。
- 使用 ECS 架构时注意 `TESS` 原则，即 `thin command, explicit state, single truth, simple system`，system 注意解耦。
- `HandTracking` 直接在 system 中初始化并 start，维护一份 `truth`，需要者 query。

<!-- pico-cli:plugin-context:pico-spatial-agentic-tools:start -->
## Plugin Context

### Spatial Accessibility Runtime Fast Path

For gameplay or a business goal, load the `spatial-accessibility` Skill directly.
Reject requests requiring real-time reactions before code, device queries or dispatch.
Unknown scenes fail closed. A supplied source-proven static initial state uses one goal
call without an extra setup query; cosmetic NPC movement alone does not reject the task.

For a clear single action, when project instructions already declare the CLI entry, device,
package, target and action arguments, use this fast path:
- execute exactly one declared `interact act` command, one `interact route` command for a
  Contract-declared cross-surface target, or one `interact batch` command for multiple
  ordered actions;
- do not read additional plugin context, invoke a Skill, inspect source, query first, call
  `--help`, or repeat a performed mutation;
- use `--action <string-key>` and `--arguments '<json-object>'`; never use `--args`,
  `--key`, or put JSON after `--action`;
- append `--refresh never --compact --format json` for local transform actions;
- return dispatch results separately from application goal completion; `performed` is not
  completion evidence.

Exact single-action shape:

```bash
pico-cli interact act --device <serial> --package <package> \
  --semantic-id <semantic-id> --action <string-key> \
  --arguments '<json-object>' --refresh never --compact --format json
```

Exact cross-surface shape:

```bash
pico-cli interact route --device <serial> --project <app-project> \
  --component <contract-id> --action <string-key> \
  --arguments '<json-object>' --compact --format json
```

For development, authoring, audit, unknown targets or arguments, ambiguity, or runtime failure, read `./PICO-SPATIAL-AGENTIC-TOOLS.AGENTS.md` for the full PICO Spatial plugin guidance.
<!-- pico-cli:plugin-context:pico-spatial-agentic-tools:end -->
