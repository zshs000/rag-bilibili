import { ElMessage } from "element-plus";

import { ERROR_CODES, ERROR_MESSAGES } from "../constants/error-codes";

export function normalizeError(error) {
  if (error?.normalized) {
    return error;
  }

  const payload = error?.response?.data;
  const responseCode = payload?.code ?? error?.response?.status;
  const code = responseCode ?? ERROR_CODES.SYSTEM_ERROR;

  return {
    normalized: true,
    code,
    message: payload?.message || (responseCode != null && ERROR_MESSAGES[responseCode])
      || error?.message || ERROR_MESSAGES[code] || "系统错误，请稍后重试。",
    detail: payload || error,
  };
}

export function notifyError(error, customMessage) {
  const normalized = normalizeError(error);
  ElMessage.error(customMessage || normalized.message);
  return normalized;
}
