/**
 * 极简的进程内缓存 + 请求合并。
 *
 * 为什么需要：切换页面会把组件卸载，回来时 `useEffect` 重新拉一遍网络数据——
 * 版本清单、加载器清单、加载器版本这些"几小时内不会变"的东西每次都重来，
 * 体验就是"每切一次页都像重开一次"。
 *
 * 设计取舍（都很克制）：
 * - **只在内存里**，不落盘：启动器关掉就没了，不需要失效策略；
 * - **TTL + 手动 `force`**：数据会变，但不必实时。需要最新值时调用方传 `force`；
 * - **请求合并**：同一个 key 的并发请求只发一次，避免快速点两次发两遍；
 * - **失败不缓存**：报错立即丢弃，下次自动重试，不会把一次网络抖动记成"永久失败"。
 */

interface Entry<T> {
  value: T;
  at: number;
}

const store = new Map<string, Entry<unknown>>();
const inflight = new Map<string, Promise<unknown>>();

/** 多久算过期（毫秒）。默认 5 分钟：清单类数据够用，又不会真的"永远旧"。 */
export const DEFAULT_TTL_MS = 5 * 60 * 1000;

/**
 * 取值：命中且未过期直接返回；否则发起（或复用进行中的）请求。
 *
 * @param key    缓存键，调用方自己保证语义唯一（例如 `versions:true`）
 * @param load   真正的加载函数
 * @param options `ttlMs` 覆盖默认 TTL；`force` 跳过已有缓存
 */
export async function cached<T>(
  key: string,
  load: () => Promise<T>,
  options: { ttlMs?: number; force?: boolean } = {},
): Promise<T> {
  const ttl = options.ttlMs ?? DEFAULT_TTL_MS;
  if (!options.force) {
    const hit = store.get(key) as Entry<T> | undefined;
    if (hit && Date.now() - hit.at < ttl) {
      return hit.value;
    }
    const pending = inflight.get(key) as Promise<T> | undefined;
    if (pending) {
      return pending;
    }
  }

  const promise = load()
    .then((value) => {
      // 空数组不缓存：一次瞬时失败/清单未就绪不该让界面在 5 分钟内一直显示"没有版本"。
      // （这条是"加载器版本误报 0 个"的一半成因，另一半是 Core 侧按稳定版过滤。）
      const empty = Array.isArray(value) && value.length === 0;
      if (!empty) {
        store.set(key, { value, at: Date.now() });
      }
      return value;
    })
    .finally(() => {
      inflight.delete(key);
    });
  inflight.set(key, promise);
  return promise;
}

/** 只读缓存（同步）：用于首帧先渲染旧数据、再后台刷新。 */
export function peek<T>(key: string): T | undefined {
  return (store.get(key) as Entry<T> | undefined)?.value;
}

/** 手动作废（例如装完游戏后想让版本清单重算）。 */
export function invalidate(prefix: string): void {
  for (const key of [...store.keys()]) {
    if (key.startsWith(prefix)) {
      store.delete(key);
    }
  }
  for (const key of [...inflight.keys()]) {
    if (key.startsWith(prefix)) {
      inflight.delete(key);
    }
  }
}

/** 仅测试/排障用。 */
export function clearAll(): void {
  store.clear();
  inflight.clear();
}
