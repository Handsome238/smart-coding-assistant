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
    codeDrafts?: boolean
    submissions?: boolean
    submissionInputs?: boolean
    conversations?: boolean
    modelTutor?: boolean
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

export interface Page<T> {
  items: T[]
  nextCursor: string | null
  hasMore: boolean
}

export type ExerciseStatus = 'DRAFT' | 'CONFIRMED'
export interface ExerciseSummary {
  exerciseId: string
  title: string
  status: ExerciseStatus
  currentExerciseVersion: number | null
  currentTestVersion: number | null
  lastPracticedAt: string | null
  practiceStatus: 'NOT_STARTED' | 'IN_PROGRESS' | 'USER_TESTS_MATCHED' | 'NEEDS_ATTENTION'
  updatedAt: string
}

export interface CreateExercise {
  title: string
  rawStatement: string
  language: 'java'
  entryMode: 'JAVA_METHOD' | 'JAVA_MAIN'
}

export interface CreatedExercise {
  exerciseId: string
  status: 'DRAFT'
  draftRevision: 1
  currentExerciseVersion: null
  currentTestVersion: null
  createdAt: string
}

// §2, §3.8. 这里读的是候选定义，不能用于提交或运行。
export type JavaType = 'int' | 'long' | 'boolean' | 'String' | 'int[]' | 'long[]' | 'String[]'
type ElementSchema =
  | { type: 'integer'; minimum?: number; maximum?: number }
  | { type: 'string'; minLength?: number; maxLength?: number }
  | { type: 'string'; pattern: '^-?(0|[1-9][0-9]*)$' }
export type ValueSchema =
  | ElementSchema
  | { type: 'boolean' }
  | { type: 'array'; items: ElementSchema; minItems?: number; maxItems?: number }

export interface ExerciseDefinition {
  title: string
  statement: string
  entrySpec:
    | {
        mode: 'JAVA_MAIN'
        className: 'Main'
        methodName: 'main'
        parameters: [{ name: 'args'; type: 'String[]' }]
        returnType: 'void'
      }
    | {
        mode: 'JAVA_METHOD'
        className: 'Solution'
        methodName: string
        parameters: { name: string; type: JavaType }[]
        returnType: JavaType
      }
  inputSchema: {
    type: 'object'
    properties: Record<string, ValueSchema>
    required: string[]
    additionalProperties: false
  }
  outputSchema: ValueSchema
  constraints: string[]
  constraintsConfirmed: boolean
  constraintSchema: null
}

export interface ExerciseDraft {
  exerciseId: string
  draftRevision: number
  title: string
  rawStatement: string
  definition: ExerciseDefinition | null
  extractionId: string | null
  updatedAt: string
}

export interface Versions {
  exerciseVersion: number
  testVersion: number
}
export type CaseValue = number | string | boolean | string[] | number[]
export interface TestCaseWrite {
  caseId?: string
  input: Record<string, CaseValue>
  expectedProvided: boolean
  expected: CaseValue | null
  comparator: { type: 'EXACT_JSON' | 'EXACT_TEXT'; ignoreOneFinalNewline: boolean }
  userConfirmed: boolean
  suggestionId?: string
}
export interface TestCase extends Omit<TestCaseWrite, 'userConfirmed' | 'suggestionId'> {
  caseId: string
  expectedSource: 'USER' | 'MODEL_SUGGESTED' | 'REVIEWED_REFERENCE' | null
  verificationStatus: 'UNVERIFIED' | 'USER_CONFIRMED' | 'REVIEWED'
  comparisonEligible: boolean
  suggestionId: string | null
}
export interface TestSuggestion extends Omit<TestCase, 'caseId' | 'suggestionId'> {
  suggestionId: string
  verificationStatus: 'UNVERIFIED'
  expectedSource: 'MODEL_SUGGESTED' | null
  comparisonEligible: false
}
export interface TestSet extends Versions {
  cases: TestCase[]
  createdAt: string
}
export interface ExerciseView extends ExerciseSummary {
  ownerLearnerId: string
  draftRevision: number
  definition: ExerciseDefinition | null
  testSet: TestSet | null
  capabilities: {
    compile: boolean
    run: boolean
    userTests: boolean
    trace: boolean
    prediction: boolean
    counterexample: { enabled: boolean; reason: string | null }
  }
}
export interface Confirmed extends Versions {
  exerciseId: string
  definition: ExerciseDefinition
  testSet: TestSet
  capabilities: ExerciseView['capabilities']
}
export interface ExerciseEvent extends Versions {
  historyId: string
  eventType: 'CONFIRMED' | 'DEFINITION_UPDATED' | 'TESTS_UPDATED' | 'RESTORED'
  restoredFrom: Versions | null
  createdAt: string
}
export interface Restored extends Versions {
  exerciseId: string
  restoredFrom: Versions
  needsNewSubmission: true
}
