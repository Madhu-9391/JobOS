export type AtsPlatform = "greenhouse" | "lever" | "workday" | "ashby" | "smartrecruiters" | "unknown";

export interface ResumeContext {
  fullName: string;
  email: string;
  phone?: string;
  linkedinUrl?: string;
  githubUrl?: string;
  portfolioUrl?: string;
  rawText: string;
  skills: string[];
  yearsExperience?: number;
  noticePeriodDays?: number;
  workAuthorization?: string;
}

export interface ResumeAttachment {
  fileName: string;
  mimeType: string;
  base64: string;
}

export interface DetectedField {
  selector: string;
  label: string;
  fieldType: "text" | "textarea" | "select" | "file" | "checkbox" | "radio" | "unknown";
  filledValue: string | null;
  required: boolean;
  needsHuman?: boolean;
  reason?: string;
}

export type SessionStatus =
  | "AWAITING_REVIEW"
  | "BLOCKED_CAPTCHA"
  | "BLOCKED_MFA"
  | "BLOCKED_USER_INPUT"
  | "BLOCKED_REQUIRED_FIELDS"
  | "SUBMITTED"
  | "SUBMISSION_UNVERIFIED"
  | "FAILED"
  | "EXPIRED";

export interface AutomationSession {
  id: string;
  platform: AtsPlatform;
  applicationUrl: string;
  status: SessionStatus;
  detectedFields: DetectedField[];
  screenshotBase64: string;
  message?: string;
  createdAt: number;
  pagesVisited?: number;
  unresolvedRequiredFields?: string[];
  autoSubmitAttempted?: boolean;
}
