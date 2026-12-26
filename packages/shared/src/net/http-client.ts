// HTTP 传输层：uni.request 的最小封装（超时、鉴权头、错误归一）。
//
// 两端原来各有一份，逐字节相同，只差一个入参类型 —— 这里取更宽的那个（见 get/post 上的注释）。
// 它不属于 UI，所以放在 shared 而不是 ui：ops-web 之外的任何端都可能用到。
import { STORAGE } from "@shared/utils/constants";
import { currentLang } from "@shared/utils/locale";
import { netText } from "@shared/net/net-text";
import type { Result } from "@shared/types";

const BASE = import.meta.env.VITE_API_BASE || "";

/**
 * 请求超时。**此前一处都没设** —— `uni.request` 不给 timeout 时，请求挂住就一直挂着，
 * 调用方的 `pending` 永远不落下来：界面上就是「计算价格…」转到天荒地老，
 * 既不报错也不重试，用户只能杀掉重进（2026-10-08 线上遇到）。
 *
 * 20 秒：算价要过优惠/库存/运费几段，比普通查询慢；再长就不如告诉用户重试。
 * 上传另给（见 uploadFile）：传图走的是流量，慢是正常的。
 */
const TIMEOUT_MS = 20_000;
/** 上传超时放宽：一张手机直出照片在弱网下几十秒是常事 */
const UPLOAD_TIMEOUT_MS = 60_000;

export class ApiError extends Error {
  /**
   * @param data 失败响应里的 `data`（可选）。有的域把机器可读的失败原因放在这里 ——
   *   例如打印中心的 `{ key: "print.extraCopiesNotAllowed" }`，端上按 key 给出具体文案；丢掉它就只剩一句泛话。
   */
  constructor(
    public code: number,
    msg: string,
    public data?: unknown,
  ) {
    super(msg);
  }
}

/**
 * 三条出口（request / uploadFile / downloadBinary）共用的请求头：登录态 + 界面语言。
 *
 * 语言每次现取。不带的话后端 `I18nConfig` 一律回简体，英文 / 阿文界面上弹出来的就是中文。
 * 取值就是 `zh-CN` / `en` / `ar`，后端都认；这个头在跨域安全名单里，不会多出预检。
 */
function baseHeader(token: string): Record<string, string> {
  return {
    "Accept-Language": currentLang(),
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
  };
}

/** 请求没到后端。系统的原文（`request:fail …`）只进日志，用户看到的是界面语言的一句话 */
function networkError(path: string, errMsg?: string): ApiError {
  console.warn(`[net] ${path}`, errMsg);
  return new ApiError(-1, netText("network"));
}

/** 到了后端但回的不是约定的包体（网关 502 的 HTML 之类） */
function badResponse(path: string, statusCode: number): ApiError {
  console.warn(`[net] ${path} 响应格式不符合契约，HTTP ${statusCode}`);
  return new ApiError(-1, netText("badResponse"));
}

type Method = "GET" | "POST" | "PUT" | "DELETE";

/**
 * 登录失效时做什么 —— **由各端在 App 壳上注册一次**。
 *
 * 为什么放在传输层而不是各页各自 catch：401 可能从任何一个请求上回来，
 * 而「哪一页发的请求」与「该去哪」无关。C 端此前一处也没接，
 * 令牌一过期（重启后端、放一夜）整页就是空白 + 一个未捕获错误 ——
 * 没有提示、没有跳转，刷新也一样，因为 token 还在存储里躺着。
 * B 端接过，但只接在 `ensureScope` 一处，别的请求上的 401 同样什么也不发生。
 */
export interface UnauthorizedContext { requestToken: string }
let onUnauthorized: ((context: UnauthorizedContext) => void) | null = null;
/** 同一轮里只触发一次：一屏并发三个请求就跳三次，会把提示刷掉、把路由搅乱 */
let handling = false;

export function setUnauthorizedHandler(fn: (context: UnauthorizedContext) => void): void {
  onUnauthorized = fn;
}

/**
 * 被拒了要做什么 —— **多半是权限变了，而这一页的入口还是旧的**。
 *
 * 判权在后端是现算的（改完下一个请求就生效），而端上的 `perms` 是
 * 启动那一刻拉的。中间这个窗口里，界面上会留着一个后端已经不允许的按钮。
 * 这是设计上接受的代价 —— 但既然接受，被拒的那一下就必须做两件事：
 * 告诉他发生了什么，以及**把入口收掉**，别让他对着一个点不动的按钮反复点。
 *
 * <p>注意判的是**业务码不是 HTTP 状态**：这套后端除 401 外一律 200 + 包体码
 * （见 GlobalExceptionHandler 的类注释）。
 *
 * <p>C 端不注册它：那边没有 RBAC，只有属主鉴权 ——
 * 「这单不是你的」不会因为刷新一下就变成你的。
 */
let onForbidden: (() => void) | null = null;
let handlingForbidden = false;

/** 10403 通用无权限 · 70006 B 端角色不够（「去找店主」那条） */
const FORBIDDEN_CODES = [10403, 70006];

export function setForbiddenHandler(fn: () => void): void {
  onForbidden = fn;
}

/**
 * 丢掉值为 `undefined` / `null` 的字段。
 *
 * <p><b>GET 时这不是洁癖，是正确性。</b> `uni.request` 把 `data` 拼进查询串，
 * 而 `undefined` 会被拼成**字面量字符串** `"undefined"`：
 * 未绑社区的游客请求 `/mp/merchant?communityNo=undefined`，
 * 后端把它当成一个真实社区去过滤，于是**返回 1 家而不是 6 家** ——
 * 不报错、不空白，只是少了五家店，而谁也不会怀疑「没传的参数」。
 * 2026-08-22 在小程序真机链路上抓到（nginx 日志里那行 `communityNo=undefined`）。
 *
 * <p>POST 时丢掉它们也对：JSON 里 `undefined` 本来就不该出现。
 * 只处理普通对象 —— 数组与 FormData 原样透传。
 */
function pruneUndefined(data?: object): Record<string, unknown> | undefined {
  if (!data || Array.isArray(data) || Object.getPrototypeOf(data) !== Object.prototype) {
    return data as Record<string, unknown> | undefined;
  }
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(data)) {
    if (v !== undefined && v !== null) {
      out[k] = v;
    }
  }
  return out;
}

/**
 * 端标识（{@code X-Client}）：MP / APP / H5。
 *
 * **不全局发**：下单接口里的积分策略也读这个头（禁用名单 —— 没带头的一律放行），
 * 全局一发，运营配过的端策略就会突然开始生效，那是物流之外的行为变化。
 * 所以只给需要「按端区分展示」的读接口带（物流：小程序给微信插件、App / H5 给自建轨迹），
 * 由端点表里的 `clientTag: true` 声明。
 */
export function clientTag(): string {
  try {
    const p = (uni.getSystemInfoSync() as { uniPlatform?: string }).uniPlatform ?? "";
    if (p === "app") return "APP";
    if (p === "web" || p === "h5") return "H5";
    return "MP";
  } catch {
    return "MP";
  }
}

export function request<T>(
  method: Method,
  path: string,
  data?: object,
  extraHeaders?: Record<string, string>,
): Promise<T> {
  const token = uni.getStorageSync(STORAGE.token) as string;
  /*
   * B 端当前门店。**放请求头而不是每个接口加参数** —— 它是整个会话的上下文，
   * 不是某个查询的条件；加成参数的话每加一个接口都要记得带，漏一个就静默看错门店。
   * C 端没有这个值，读出来是空字符串，不会带上。
   */
  const storeNo = uni.getStorageSync(STORAGE.storeNo) as string;
  return new Promise((resolve, reject) => {
    uni.request({
      url: `${BASE}${path}`,
      method,
      timeout: TIMEOUT_MS,
      data: pruneUndefined(data),
      header: {
        "Content-Type": "application/json",
        ...baseHeader(token),
        ...(storeNo ? { "X-Store-No": storeNo } : {}),
        ...(extraHeaders ?? {}),
      },
      success(res) {
        const body = res.data as Result<T>;
        if (res.statusCode === 401) {
          const current = (uni.getStorageSync(STORAGE.token) as string) || "";
          if (current === (token || "")) uni.removeStorageSync(STORAGE.token);
          if (current === (token || "") && onUnauthorized && !handling) {
            handling = true;
            onUnauthorized({ requestToken: token || "" });
            // 下一轮宏任务放开：这一屏的并发请求算同一轮，用户下次点才是新一轮
            setTimeout(() => (handling = false), 0);
          }
          reject(new ApiError(401, netText("sessionExpired")));
          return;
        }
        if (!body || typeof body.code !== "number") {
          reject(badResponse(path, res.statusCode));
          return;
        }
        if (body.code !== 0) {
          if (FORBIDDEN_CODES.includes(body.code) && onForbidden && !handlingForbidden) {
            handlingForbidden = true;
            onForbidden();
            setTimeout(() => (handlingForbidden = false), 0);
          }
          reject(new ApiError(body.code, body.msg || netText("requestFailed"), body.data));
          return;
        }
        resolve(body.data);
      },
      fail(err) {
        reject(networkError(path, err.errMsg));
      },
    });
  });
}

/** 传的是什么 → 413 时那句话 */
const TOO_BIG = {
  image: "tooBigImage",
  avatar: "tooBigAvatar",
  cert: "tooBigCert",
  zip: "tooBigZip",
} as const;

/**
 * 文件上传。**不能用 {@link request}** —— 那是 uni.request（JSON body），
 * 后端 `/biz/upload/image` 要的是 multipart 文件流（`@RequestParam("file") MultipartFile`）。
 * 之前 mUploadImage 走 http.post 把**本地临时路径字符串**当 JSON 发过去，
 * 服务端拿不到文件，真机上「上传图片不能用」就是这么来的（mock 下返假 URL 才看不出）。
 *
 * @param filePath uni.chooseImage 给的端上临时路径
 * @param formData 附加表单字段（如 bizType）。**不要手写 Content-Type** ——
 *                 uploadFile 自己按 multipart 组 boundary，手设会破坏它。
 */
export function uploadFile<T>(
  path: string,
  filePath: string,
  formData?: Record<string, string>,
  /**
   * 413 时说什么。**不给就按「这个文件」说，不要替它猜成图片** ——
   * 这个函数同时在传商品图、证照、头像和**整个压缩包**，
   * 而 413 的响应体是空的（容器在进 Controller 之前就拒了），
   * 这里是端上唯一能说话的地方。2026-10-08 线上实况：商家导入压缩包
   * 得到的提示是「图片太大，请换一张小一点的」—— 与他做的事无关的一句话。
   */
  what?: keyof typeof TOO_BIG,
): Promise<T> {
  const token = uni.getStorageSync(STORAGE.token) as string;
  const storeNo = uni.getStorageSync(STORAGE.storeNo) as string;
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: `${BASE}${path}`,
      filePath,
      name: "file",
      timeout: UPLOAD_TIMEOUT_MS,
      formData,
      header: {
        ...baseHeader(token),
        ...(storeNo ? { "X-Store-No": storeNo } : {}),
      },
      success(res) {
        /*
         * **先看状态码再解析包体** —— 顺序反了就把所有「没有包体的失败」
         * 说成了「响应格式不符合契约」。最常撞上的是 413：容器在进 Controller
         * 之前就拒了超大文件，响应体是空的，于是商家传一张 2MB 的商品照片，
         * 得到的提示是「响应格式不符合契约」，一个字都没说到大小上。
         */
        if (res.statusCode === 413) {
          reject(new ApiError(413, netText(what ? TOO_BIG[what] : "tooBig")));
          return;
        }
        // uploadFile 的响应体是**字符串**，要自己解析
        let body: Result<T>;
        try {
          body = JSON.parse(res.data as string) as Result<T>;
        } catch {
          reject(badResponse(path, res.statusCode));
          return;
        }
        if (res.statusCode === 401) {
          const current = (uni.getStorageSync(STORAGE.token) as string) || "";
          if (current === (token || "")) uni.removeStorageSync(STORAGE.token);
          if (current === (token || "") && onUnauthorized && !handling) {
            handling = true;
            onUnauthorized({ requestToken: token || "" });
            setTimeout(() => (handling = false), 0);
          }
          reject(new ApiError(401, netText("sessionExpired")));
          return;
        }
        if (!body || typeof body.code !== "number") {
          reject(badResponse(path, res.statusCode));
          return;
        }
        if (body.code !== 0) {
          reject(new ApiError(body.code, body.msg || netText("uploadFailed")));
          return;
        }
        resolve(body.data);
      },
      fail(err) {
        reject(networkError(path, err.errMsg));
      },
    });
  });
}

/**
 * 下载二进制（导出的 xlsx 之类），带登录态。
 *
 * <p><b>不用 uni.downloadFile</b>：小程序要为它另配一份「downloadFile 合法域名」，而 request 的域名早就配好了。
 * 后端出错时回的是 200 + JSON 包体（业务码），不是文件 —— 所以看头两个字节：不是 {@code PK}（zip）就当错误解析。
 */
export function downloadBinary(path: string, params?: object): Promise<ArrayBuffer> {
  const token = uni.getStorageSync(STORAGE.token) as string;
  return new Promise((resolve, reject) => {
    uni.request({
      url: `${BASE}${path}`,
      method: "GET",
      timeout: TIMEOUT_MS,
      data: pruneUndefined(params),
      responseType: "arraybuffer",
      header: baseHeader(token),
      success(res) {
        if (res.statusCode === 401) {
          uni.removeStorageSync(STORAGE.token);
          reject(new ApiError(401, netText("sessionExpired")));
          return;
        }
        const buf = res.data as ArrayBuffer;
        const head = new Uint8Array(buf, 0, Math.min(2, buf.byteLength));
        if (head.length === 2 && head[0] === 0x50 && head[1] === 0x4b) {
          resolve(buf);
          return;
        }
        try {
          const body = JSON.parse(utf8(new Uint8Array(buf))) as Result<unknown>;
          reject(new ApiError(body.code ?? -1, body.msg || netText("downloadFailed")));
        } catch {
          reject(badResponse(path, res.statusCode));
        }
      },
      fail(err) {
        reject(networkError(path, err.errMsg));
      },
    });
  });
}

/** 小程序低版本基础库没有 TextDecoder；错误包体很小，手解 UTF-8 就够 */
function utf8(bytes: Uint8Array): string {
  let s = "";
  for (let i = 0; i < bytes.length; i++) s += "%" + (bytes[i] ?? 0).toString(16).padStart(2, "0");
  return decodeURIComponent(s);
}

export const http = {
  // 入参用 object 而非 Record<string, unknown>：契约里的 payload 是具名接口
  // （LoginReq / GoodsDraft…），具名接口没有索引签名，用 Record 会在每个调用点报错。
  get: <T>(path: string, params?: object, headers?: Record<string, string>) =>
    request<T>("GET", path, params, headers),
  post: <T>(path: string, data?: object, headers?: Record<string, string>) =>
    request<T>("POST", path, data, headers),
  put: <T>(path: string, data?: object, headers?: Record<string, string>) => request<T>("PUT", path, data, headers),
  del: <T>(path: string, data?: object) => request<T>("DELETE", path, data),
  uploadFile,
  downloadBinary,
};

/** 幂等 key：下单等写操作必带，防重复提交 */
export function idempotencyKey(): string {
  return `${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}
