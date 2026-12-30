import assert from 'node:assert/strict'
import { describe, it } from 'node:test'
import {
  AGUI_EVENTS,
  createAguiPhaseAccumulator,
  normalizeAguiFrame,
  normalizeChatStreamFrame,
  parseSseBlock
} from './streamFrames.ts'

describe('parseSseBlock', () => {
  it('忽略心跳注释帧', () => {
    assert.equal(parseSseBlock(': heartbeat'), null)
    assert.equal(parseSseBlock(': keep-alive\nevent: thinking'), null)
  })

  it('解析事件名与 JSON 数据，保留非 JSON 原文', () => {
    assert.deepEqual(parseSseBlock('event: thinking\ndata: {"seq":1}'), {
      event: 'thinking',
      data: { seq: 1 }
    })
    assert.deepEqual(parseSseBlock('data: plain text'), { event: 'message', data: 'plain text' })
  })
})

describe('normalizeChatStreamFrame', () => {
  it('归一化 thinking 帧的阶段序号、标识、摘要与耗时', () => {
    const effect = normalizeChatStreamFrame('thinking', {
      seq: 3,
      phase: 'ACT',
      summary: '查询需求列表',
      elapsedMs: 240
    })
    assert.deepEqual(effect.thinking, { seq: 3, phase: 'ACT', summary: '查询需求列表', elapsedMs: 240 })
    assert.equal(effect.loading, '查询需求列表')
    assert.equal(effect.received, true)
    assert.equal(effect.finished, undefined)
  })

  it('归一化 result 与 error 帧，未知帧返回空效果', () => {
    const result = normalizeChatStreamFrame('result', { text: '已完成', status: 'COMPLETED' })
    assert.equal(result.meta?.text, '已完成')
    assert.equal(result.finished, true)

    const error = normalizeChatStreamFrame('error', { message: '模型通道异常', traceId: 't-1' })
    assert.deepEqual(error.error, { message: '模型通道异常', traceId: 't-1' })
    assert.equal(error.finished, true)

    assert.deepEqual(normalizeChatStreamFrame('unknown', { text: 'x' }), {})
  })
})

describe('normalizeAguiFrame', () => {
  it('文本增量按序产出，生命周期帧不生成正文或空白阶段', () => {
    const acc = createAguiPhaseAccumulator()
    const started = normalizeAguiFrame(AGUI_EVENTS.RUN_STARTED, { type: AGUI_EVENTS.RUN_STARTED }, acc)
    assert.equal(started.received, true)
    assert.equal(started.textDelta, undefined)
    assert.equal(started.thinking, undefined)

    const first = normalizeAguiFrame(AGUI_EVENTS.TEXT_MESSAGE_CONTENT, { delta: '你好' }, acc)
    const second = normalizeAguiFrame(AGUI_EVENTS.TEXT_MESSAGE_CONTENT, { delta: '，世界' }, acc)
    assert.equal(first.textDelta, '你好')
    assert.equal(second.textDelta, '，世界')
    assert.equal([first.textDelta, second.textDelta].join(''), '你好，世界')

    for (const type of [
      AGUI_EVENTS.REASONING_MESSAGE_START,
      AGUI_EVENTS.REASONING_MESSAGE_END,
      AGUI_EVENTS.TEXT_MESSAGE_START,
      AGUI_EVENTS.TEXT_MESSAGE_END,
      AGUI_EVENTS.TOOL_CALL_START,
      AGUI_EVENTS.TOOL_CALL_END
    ]) {
      const effect = normalizeAguiFrame(type, { type }, acc)
      assert.equal(effect.textDelta, undefined)
      assert.equal(effect.thinking, undefined)
      assert.equal(effect.received, true)
    }
    assert.equal(normalizeAguiFrame(AGUI_EVENTS.TOOL_CALL_START, { type: AGUI_EVENTS.TOOL_CALL_START }, acc).loading, '正在执行动作…')
  })

  it('RUN_FINISHED 携带中断与 outcome，RUN_ERROR 输出可读错误', () => {
    const acc = createAguiPhaseAccumulator()
    const interrupt = { interruptId: 'wf-1-write-confirm', phase: 'confirm_write', prompt: '确认写入', options: ['APPROVE', 'REJECT'] }
    const finished = normalizeAguiFrame(AGUI_EVENTS.RUN_FINISHED, {
      type: AGUI_EVENTS.RUN_FINISHED,
      outcome: { status: 'interrupted', traceId: 't-2', interrupts: [interrupt] }
    }, acc)
    assert.deepEqual(finished.interrupt, interrupt)
    assert.equal(finished.outcome?.status, 'interrupted')
    assert.equal(finished.textDelta, undefined)
    assert.equal(finished.finished, true)

    const failed = normalizeAguiFrame(AGUI_EVENTS.RUN_ERROR, {
      type: AGUI_EVENTS.RUN_ERROR,
      delta: '问答服务暂不可用，请稍后重试',
      outcome: { traceId: 't-3' }
    }, acc)
    assert.equal(failed.error?.message, '问答服务暂不可用，请稍后重试')
    assert.equal(failed.error?.traceId, 't-3')
    assert.equal(failed.finished, true)
  })

  it('未知扩展事件返回空效果，不拼入正文', () => {
    const effect = normalizeAguiFrame('CUSTOM_DEBUG', { type: 'CUSTOM_DEBUG', delta: '原始思维链' })
    assert.deepEqual(effect, {})
  })
})

describe('AG-UI 阶段累积还原', () => {
  it('把 REASONING_MESSAGE_CONTENT 与 CUSTOM(phase,seq) 配对为同一条阶段', () => {
    const acc = createAguiPhaseAccumulator()
    const content = normalizeAguiFrame(AGUI_EVENTS.REASONING_MESSAGE_CONTENT, {
      type: AGUI_EVENTS.REASONING_MESSAGE_CONTENT,
      messageId: 'reasoning-2',
      delta: '查询需求列表'
    }, acc)
    const custom = normalizeAguiFrame(AGUI_EVENTS.CUSTOM, {
      type: AGUI_EVENTS.CUSTOM,
      name: 'phase',
      value: { phase: 'ACT', seq: 2 }
    }, acc)

    assert.deepEqual(content.thinking, { seq: 2, phase: 'ACT', summary: '查询需求列表', elapsedMs: 0 })
    assert.deepEqual(custom.phase, { phase: 'ACT', seq: 2 })
    assert.equal(custom.thinking, undefined)
  })

  it('缺失 CUSTOM 时保留摘要并回退 phase=ANSWER', () => {
    const acc = createAguiPhaseAccumulator()
    const effect = normalizeAguiFrame(AGUI_EVENTS.REASONING_MESSAGE_CONTENT, {
      type: AGUI_EVENTS.REASONING_MESSAGE_CONTENT,
      messageId: 'reasoning-5',
      delta: '正在整理答复'
    }, acc)
    assert.deepEqual(effect.thinking, { seq: 5, phase: 'ANSWER', summary: '正在整理答复', elapsedMs: 0 })
  })

  it('CUSTOM 先于 CONTENT 到达仍能回填阶段，且不重复追加', () => {
    const acc = createAguiPhaseAccumulator()
    const custom = normalizeAguiFrame(AGUI_EVENTS.CUSTOM, {
      type: AGUI_EVENTS.CUSTOM,
      name: 'phase',
      value: { phase: 'PLAN', seq: 4 }
    }, acc)
    const content = normalizeAguiFrame(AGUI_EVENTS.REASONING_MESSAGE_CONTENT, {
      type: AGUI_EVENTS.REASONING_MESSAGE_CONTENT,
      messageId: 'reasoning-4',
      delta: '正在梳理步骤'
    }, acc)
    const duplicate = normalizeAguiFrame(AGUI_EVENTS.REASONING_MESSAGE_CONTENT, {
      type: AGUI_EVENTS.REASONING_MESSAGE_CONTENT,
      messageId: 'reasoning-4',
      delta: '正在梳理步骤'
    }, acc)

    assert.deepEqual(custom.phase, { phase: 'PLAN', seq: 4 })
    assert.deepEqual(content.thinking, { seq: 4, phase: 'PLAN', summary: '正在梳理步骤', elapsedMs: 0 })
    assert.equal(duplicate.thinking, undefined)
  })

  it('多轮阶段按各自 seq 独立还原', () => {
    const acc = createAguiPhaseAccumulator()
    const steps: unknown[] = []
    for (let seq = 1; seq <= 3; seq++) {
      const content = normalizeAguiFrame(AGUI_EVENTS.REASONING_MESSAGE_CONTENT, {
        type: AGUI_EVENTS.REASONING_MESSAGE_CONTENT,
        messageId: `reasoning-${seq}`,
        delta: `阶段${seq}`
      }, acc)
      const custom = normalizeAguiFrame(AGUI_EVENTS.CUSTOM, {
        type: AGUI_EVENTS.CUSTOM,
        name: 'phase',
        value: { phase: 'ACT', seq }
      }, acc)
      assert.ok(content.thinking)
      steps.push(content.thinking)
      assert.deepEqual(custom.phase, { phase: 'ACT', seq })
    }
    assert.deepEqual(steps, [
      { seq: 1, phase: 'ACT', summary: '阶段1', elapsedMs: 0 },
      { seq: 2, phase: 'ACT', summary: '阶段2', elapsedMs: 0 },
      { seq: 3, phase: 'ACT', summary: '阶段3', elapsedMs: 0 }
    ])
  })
})

describe('后端帧序列回放', () => {
  it('默认 SSE 流：心跳不产生副作用，阶段逐条可见，result 补齐元信息', () => {
    const blocks = [
      ': heartbeat',
      'event: thinking\ndata: {"seq":1,"phase":"UNDERSTAND","summary":"理解你的需求","elapsedMs":12}',
      'event: thinking\ndata: {"seq":2,"phase":"ACT","summary":"查询需求列表","elapsedMs":80}',
      ': heartbeat',
      'event: result\ndata: {"sessionId":"s1","taskId":"t1","text":"共 3 条","status":"COMPLETED","steps":["理解你的需求","查询需求列表"]}'
    ]
    const effects = blocks
      .map(parseSseBlock)
      .filter((frame): frame is NonNullable<typeof frame> => frame !== null)
      .map(frame => normalizeChatStreamFrame(frame.event, frame.data))
    assert.equal(effects.length, 3)
    assert.deepEqual(
      effects.filter(e => e.thinking).map(e => e.thinking?.summary),
      ['理解你的需求', '查询需求列表']
    )
    assert.equal(effects[2].meta?.text, '共 3 条')
    assert.equal(effects[2].finished, true)
  })

  it('AG-UI 流：全部有效帧按语义消费，未知事件与心跳忽略', () => {
    const blocks = [
      ': heartbeat',
      'event: RUN_STARTED\ndata: {"type":"RUN_STARTED","threadId":"s1","runId":"t1"}',
      'event: REASONING_MESSAGE_CONTENT\ndata: {"type":"REASONING_MESSAGE_CONTENT","threadId":"s1","runId":"t1","messageId":"reasoning-1","delta":"理解你的需求"}',
      'event: CUSTOM\ndata: {"type":"CUSTOM","threadId":"s1","runId":"t1","name":"phase","value":{"phase":"UNDERSTAND","seq":1}}',
      'event: TOOL_CALL_START\ndata: {"type":"TOOL_CALL_START","threadId":"s1","runId":"t1"}',
      'event: TOOL_CALL_END\ndata: {"type":"TOOL_CALL_END","threadId":"s1","runId":"t1"}',
      'event: TEXT_MESSAGE_CONTENT\ndata: {"type":"TEXT_MESSAGE_CONTENT","threadId":"s1","runId":"t1","delta":"共 3 条"}',
      'event: RUN_FINISHED\ndata: {"type":"RUN_FINISHED","threadId":"s1","runId":"t1","outcome":{"status":"completed","interrupts":[]}}',
      'event: CUSTOM_DEBUG\ndata: {"type":"CUSTOM_DEBUG","delta":"原始思维链"}'
    ]
    const acc = createAguiPhaseAccumulator()
    const effects = blocks
      .map(parseSseBlock)
      .filter((frame): frame is NonNullable<typeof frame> => frame !== null)
      .map(frame => normalizeAguiFrame(frame.event, frame.data, acc))
    const nonEmpty = effects.filter(e => Object.keys(e).length > 0)
    assert.equal(nonEmpty.length, 7)
    assert.equal(nonEmpty[1].thinking?.phase, 'UNDERSTAND')
    assert.equal(nonEmpty[3].loading, '正在执行动作…')
    assert.equal(nonEmpty[4].loading, '正在查看结果…')
    assert.equal(nonEmpty[5].textDelta, '共 3 条')
    assert.equal(nonEmpty[6].finished, true)
    assert.equal(nonEmpty[6].outcome?.status, 'completed')
    assert.equal(effects[7].textDelta, undefined)
    assert.deepEqual(effects[7], {})
  })
})
