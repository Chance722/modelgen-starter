/* eslint-disable */
/* tslint:disable */
// @ts-nocheck

import type { AxiosInstance } from 'axios';
import type { POSTApiDiagCreate } from './req/POSTApiDiagCreate';
import type { POSTApiDiagCreateRes } from './res/POSTApiDiagCreate';

// helper 函数
interface PlatObject {
  [k: string]: any
}
const makeFormData = (req: any) => {
  if (!req) return;

  const formData = new FormData();
  for (const key in req) {
    if (Object.prototype.hasOwnProperty.call(req, key)) {
      const element = req[key];
      formData.append(key, element);
    }
  }
  return formData;
};
const omit = (originalObject = {}, keysToOmit: string[] = []) => {
  const clonedObject: PlatObject = { ...originalObject };
  for (const path of keysToOmit) {
    delete clonedObject[path];
  }
  return clonedObject;
};
const makeRequestUrl = (url: string, params?: Record<string, any>) => {
  if (typeof params !== "undefined") {
    return url + "?" + new URLSearchParams(params);
  }
  return url;
};
const pick = (originalObject: Record<string, any> = {}, keysToPick: string[]) => {
  return keysToPick.reduce((acc, key) => {
    if (key in originalObject) {
      return { ...acc, [key]: originalObject[key] };
    }
    return acc;
  }, {});
}

/**
 * 未配置 modelgen.pro-domain，使用相对路径（前后端同域）。
 */
let locationPrefix = '';
export const LocationPrefix = locationPrefix

interface ApiModels {
  /** DiagController#create */
  'POST/api/diag/create': {
    req: POSTApiDiagCreate
    res: POSTApiDiagCreateRes
  }
}

const getFetchers = (request: AxiosInstance) => {
  return {
    /**
     * DiagController#create
     */
    "POST/api/diag/create": (req?: ApiModels["POST/api/diag/create"]["req"]) => {
        return request.post(
            locationPrefix + "/api/diag/create",
            req?.arg0,
            {
              headers: {
                'Content-Type': 'application/json',
              }
            },
        ).then((r) => r.data) as Promise<ApiModels["POST/api/diag/create"]["res"]>;
    }
  };
};

export default getFetchers;
