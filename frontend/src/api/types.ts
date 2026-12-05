/** 与 docs/api.md 对齐；完整业务 DTO 随对应功能实现增加。 */
export type SourceType = 'CURATED' | 'CUSTOM' | 'FREE_CODE'
export type ContextRef =
  | {
      sourceType: 'CURATED'
      problemId: string
      problemVersion: number
      exerciseId: null
      exerciseVersion: null
      testVersion: number
    }
  | {
      sourceType: 'CUSTOM'
      problemId: null
      problemVersion: null
      exerciseId: string
      exerciseVersion: number
      testVersion: number
    }
  | {
      sourceType: 'FREE_CODE'
      problemId: null
      problemVersion: null
      exerciseId: null
      exerciseVersion: null
      testVersion: null
    }

export interface ApiEnvelope<T> {
  code: string
  message: string
  data: T | null
  requestId: string
  error?: { retryable: boolean; details: { field: string; reason: string }[] }
}

export interface Session {
  sessionId: string
  learnerId: string
  displayName: string
  expiresAt: string
}
export interface StoredSession extends Session {
  accessToken: string
}

export interface Capabilities {
  languages: { id: string; enabled: boolean; compile: boolean; run: boolean; trace: boolean }[]
  features: {
    courseRetrieval: boolean
    counterexample: boolean
    prediction: boolean
    customExercises: boolean
    customExerciseDrafts?: boolean
    exerciseConfirmation?: boolean
    exerciseVersionManagement?: boolean
    freeCode: boolean
    exerciseExtraction: boolean
    algorithmViews: boolean
    recommendations: boolean
    masteryAssessment: boolean
    customCounterexample: boolean
    sse: boolean
    autonomousMultiTool: boolean
  }
  limits: {
    sourceBytes: number
    inputBytes: number
    concurrentTasks: number
    compileMs: number
    runMs: number
    searchMs: number
    traceEvents: number
    outputBytes: number
    tutorMs: number
    userCases: number
    statementChars: number
    maxToolRounds: number
    maxToolCallsPerRound: number
    maxToolCalls: number
    requestBytes: number
  }
}

/** 四类结论分别展示，不以任务 SUCCEEDED 代替算法判定。 */
export const verdictLabels = {
  PASSED_TESTS: '通过精选题库的正式测试',
  PASSED_USER_TESTS: '通过用户提供的测试用例',
  NOT_APPLICABLE: '本次运行正常结束',
  INCOMPLETE: '本次搜索未发现反例',
} as const
