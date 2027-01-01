import { computed, reactive, ref, type ComputedRef, type Ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { createRequirement, type CreateRequirementRequest } from '../api/rdmp'
import { currentUser, userOptions } from './store'
import { errText } from './errors'
import {
  WORKFLOW_WRITE_ENABLED,
  decideWorkflow,
  releaseWorkflowId,
  submitWorkflow,
  workflowIdFor,
  type WorkflowView
} from '../api/graphWorkflow'

/**
 * 新建需求逻辑（首页与需求视图共用，行为与校验规则单一来源）：
 * 表单、校验（工作流写入口开启时审批人必填）、直连提交、工作流两段式提交与审批中断卡状态。
 * 落库/驳回完成后通过 onChanged 通知调用方刷新自己的列表与统计。
 */

export interface RequirementCreateForm {
  title: string
  description: string
  type: string
  priority: string
  owner: string
  reviewer: string
  expectDate: string
}

export interface UseRequirementCreateOptions {
  onChanged?: () => void | Promise<unknown>
}

export interface UseRequirementCreate {
  createVisible: Ref<boolean>
  creating: Ref<boolean>
  createForm: RequirementCreateForm
  createFormRef: Ref<FormInstance | undefined>
  createRules: ComputedRef<FormRules>
  openCreate: () => void
  submitCreate: () => Promise<void>
  approvalVisible: Ref<boolean>
  approvalView: Ref<WorkflowView | null>
  approvalSubmitting: Ref<boolean>
  onApprovalDecide: (payload: {
    decision: 'APPROVE' | 'MODIFY' | 'REJECT'
    opinion: string
  }) => Promise<void>
}

export function useRequirementCreate(options: UseRequirementCreateOptions = {}): UseRequirementCreate {
  const notifyChanged = (): void => {
    void options.onChanged?.()
  }

  // ---------- 新建弹层（提交置灰防重） ----------

  const createVisible = ref(false)
  const creating = ref(false)
  const createForm = reactive<RequirementCreateForm>({
    title: '',
    description: '',
    type: '',
    priority: '',
    owner: '',
    reviewer: '',
    expectDate: ''
  })

  const createFormRef = ref<FormInstance>()
  /** 新建校验：写入口走工作流时审批人必填（服务端会拒绝空审批人）；直连数据面时保持原行为。 */
  const createRules = computed<FormRules>(() => ({
    title: [
      { required: true, message: '标题不能为空', trigger: 'blur' },
      { max: 200, message: '标题长度≤200', trigger: 'blur' }
    ],
    description: [
      { required: true, message: '需求描述不能为空', trigger: 'blur' },
      { max: 2000, message: '需求描述长度≤2000', trigger: 'blur' }
    ],
    type: [{ required: true, message: '类型不能为空', trigger: 'blur' }],
    priority: [{ required: true, message: '优先级不能为空', trigger: 'blur' }],
    reviewer: [{ required: true, message: '审批人不能为空', trigger: 'blur' }],
    ...(WORKFLOW_WRITE_ENABLED
      ? { reviewer: [{ required: true, message: '审批人不能为空', trigger: 'blur' }] }
      : {})
  }))

  function openCreate(): void {
    createForm.title = ''
    createForm.description = ''
    createForm.type = ''
    createForm.priority = ''
    createForm.owner = currentUser() === 'anonymous' ? '' : currentUser()
    // 走工作流时审批人缺省取当前操作人：服务端拒绝空审批人，且审批人登记后本人可批
    createForm.reviewer = WORKFLOW_WRITE_ENABLED && currentUser() !== 'anonymous' ? currentUser() : ''
    createForm.expectDate = ''
    createVisible.value = true
  }

  // ---------- 工作流中断确认（新建 / 既有评审共用） ----------

  const approvalVisible = ref(false)
  const approvalView = ref<WorkflowView | null>(null)
  const approvalSubmitting = ref(false)
  let approvalIntent = ''

  /** 按流程状态分支处理（design D7）：服务端已做脱敏，前端不再包一层文案。 */
  function handleWorkflowView(view: WorkflowView, intent: string, onAwaitingApproval?: () => void): void {
    switch (view.status) {
      case 'AWAITING_APPROVAL':
        onAwaitingApproval?.()
        approvalIntent = intent
        approvalView.value = view
        approvalVisible.value = true
        return
      case 'NEEDS_INPUT':
        ElMessage.warning(`仍需补充：${view.missingFields.join('、') || '必填信息'}`)
        return
      case 'PERSISTED':
        releaseWorkflowId(intent)
        approvalVisible.value = false
        approvalView.value = null
        ElMessage.success(`需求已写入：${view.requirementId || view.targetReqCode || '已落库'}`)
        notifyChanged()
        return
      case 'REJECTED':
        releaseWorkflowId(intent)
        approvalVisible.value = false
        approvalView.value = null
        ElMessage.info('已驳回，本次未写入需求')
        notifyChanged()
        return
      case 'FAILED':
        ElMessage.error(view.failure || '流程未完成，请稍后重试')
        return
      default:
        ElMessage.warning(view.failure || `流程状态：${view.status}`)
    }
  }

  /** 新建走审批工作流：提交只到中断点，批准后才写需求。 */
  async function submitCreateViaWorkflow(): Promise<void> {
    creating.value = true
    const intent = `create:${currentUser()}:${createForm.title.trim()}`
    try {
      const view = await submitWorkflow(
        {
          workflowId: workflowIdFor(intent),
          title: createForm.title.trim(),
          description: createForm.description.trim() || undefined,
          priority: createForm.priority || undefined,
          reviewer: createForm.reviewer.trim() || undefined
        },
        { userId: currentUser(), timeoutMs: 120_000 }
      )
      // 超时或断线时沿用同一流程标识重提，命中既有检查点，不产生第二次写入
      handleWorkflowView(view, intent, () => {
        createVisible.value = false
      })
    } catch (err) {
      ElMessage.error(errText(err))
    } finally {
      creating.value = false
    }
  }

  async function submitCreate(): Promise<void> {
    const valid = await createFormRef.value?.validate().catch(() => false)
    if (!valid) return
    if (creating.value) return
    if (WORKFLOW_WRITE_ENABLED) {
      await submitCreateViaWorkflow()
      return
    }
    creating.value = true
    try {
      const body: CreateRequirementRequest = {
        title: createForm.title.trim(),
        description: createForm.description.trim() || undefined,
        type: createForm.type || undefined,
        priority: createForm.priority || undefined,
        owner: createForm.owner.trim() || undefined,
        reviewer: createForm.reviewer.trim() || undefined,
        expectDate: createForm.expectDate || undefined
      }
      const created = await createRequirement(body, userOptions())
      createVisible.value = false
      ElMessage.success(`需求已创建：${created.reqCode}`)
      await options.onChanged?.()
    } catch (err) {
      ElMessage.error(errText(err))
    } finally {
      creating.value = false
    }
  }

  /** 中断卡决策：批准/修改后落库，驳回不写入。 */
  async function onApprovalDecide(payload: {
    decision: 'APPROVE' | 'MODIFY' | 'REJECT'
    opinion: string
  }): Promise<void> {
    const view = approvalView.value
    if (!view || approvalSubmitting.value) return
    approvalSubmitting.value = true
    try {
      const result = await decideWorkflow(
        view.workflowId,
        { decision: payload.decision, opinion: payload.opinion },
        { userId: currentUser(), timeoutMs: 120_000 }
      )
      if (result.status === 'AWAITING_APPROVAL') {
        // 决策未被接受（身份不符、驳回意见为空等）：留在卡片上如实说明原因
        approvalView.value = result
        ElMessage.error(result.failure || '决策未被接受，请检查后重试')
        return
      }
      handleWorkflowView(result, approvalIntent)
    } catch (err) {
      ElMessage.error(errText(err))
    } finally {
      approvalSubmitting.value = false
    }
  }

  return {
    createVisible,
    creating,
    createForm,
    createFormRef,
    createRules,
    openCreate,
    submitCreate,
    approvalVisible,
    approvalView,
    approvalSubmitting,
    onApprovalDecide
  }
}
