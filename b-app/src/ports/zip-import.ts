// 微信会话选择压缩包后，由服务端解压并返回媒体清单。
import { classifyZipTree, dropJunk, type ZipMedia } from "@shared/ports/zip-media";
import { api } from "@/api";

/**
 * 上一次服务端解压带回来的 txt 内容（小程序端）。
 * 端上没有本地文件可读，`readTextFile` 只能从这里取。
 */
let mpTexts: Record<string, string> = {};

/**
 * 小程序端选 zip：**从微信对话里选**（`uni.chooseMessageFile`）。
 *
 * <p>微信小程序没有「打开本机文件」这回事，能拿到文件的唯一正路是让用户
 * 先把压缩包发到某个会话（发给自己也行）再从那里选。
 * 返回临时文件路径，交给 `uni.uploadFile` 整包传上去。
 */
function pickZipFromChat(): Promise<string> {
  return new Promise((resolve, reject) => {
    uni.chooseMessageFile({
      count: 1,
      type: "file",
      extension: ["zip"],
      success: (res) => {
        const f = res.tempFiles && res.tempFiles[0];
        if (!f) reject(new Error("已取消"));
        else resolve(f.path);
      },
      fail: () => reject(new Error("已取消")),
    });
  });
}

let zipSupported = false;
// #ifdef MP-WEIXIN
zipSupported = true;
// #endif
export const ZIP_IMPORT_SUPPORTED = zipSupported;

/** 压缩包里的一个文件：**相对路径**（包里的样子）+ 图片的宽高（txt、读不到时为空） */
export interface ZipEntry {
  path: string;
  width?: number;
  height?: number;
  /**
   * 已经在服务端落库的地址（**只有小程序端有**）。
   * 有它就说明这张图不用再上传了 —— 上层据此跳过 `mUploadImage`。
   */
  url?: string;
}

/** 解压后的压缩包 */
export interface ZipImport {
  /** 解压目录的绝对路径（末尾不带 /）。上传、读 txt 时用 `${root}/${path}` */
  root: string;
  /** 相对路径清单，系统垃圾已滤掉 */
  files: ZipEntry[];
  /** 规则分类（相对路径；共用的顶层目录先剥掉 —— 「根目录的 txt」才判得出来） */
  media: ZipMedia;
}

/** 选 zip → 解压 → 相对路径清单（带宽高）+ 规则分类。上传交给上层。 */
export async function importZip(): Promise<ZipImport> {
  // #ifdef MP-WEIXIN
  /*
   * 小程序没有本地解压（plus.zip 是 App 的原生能力），改成
   * 「从微信对话选 zip → 整包上传 → 服务端拆开」。
   * 服务端顺手把每张图过完校验落进媒体库，所以回来的条目**自带 url**，
   * 上层不用再逐张 mUploadImage（见 TDD-压缩包导入服务端解压）。
   */
  const picked = await pickZipFromChat();
  const res = await api.mZipImport(picked);
  mpTexts = res.texts || {};
  const relMp = dropJunk([...res.files.map((f) => f.path), ...Object.keys(mpTexts)]);
  const byPath = new Map(res.files.map((f) => [f.path, f]));
  const filesMp: ZipEntry[] = relMp.map((path) => {
    const f = byPath.get(path);
    return f ? { path, width: f.width, height: f.height, url: f.url } : { path };
  });
  return { root: "", files: filesMp, media: classifyZipTree(relMp) };
  // #endif
  // #ifndef MP-WEIXIN
  throw new Error("请使用微信小程序导入压缩包");
  // #endif
}

/** 取上一次导入时服务端返回的文本。 */
export async function readTextFile(path: string): Promise<string | undefined> {
  return mpTexts[path];
}
