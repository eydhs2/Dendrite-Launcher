import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import {
  bootstrapCore,
  listAccounts,
  listInstances,
  listRunningGames,
  type Account,
  type CoreStatus,
  type Instance,
} from "../api";

// ---------------------------------------------------------------------------
//  全局应用状态：Core 连接 + 实例 + 账号 + 运行态
//
//  为什么合在一个 Provider：启动/删除/切换账号都会同时影响多个页面
//  （主页的启动按钮、实例列表的运行徽标、账户卡的头像），拆开会导致
//  跨 Provider 的刷新级联；单个 store 让「一次操作、一处刷新、全局生效」。
// ---------------------------------------------------------------------------

const SELECTED_INSTANCE_KEY = "dendrite.selectedInstance.v1";

interface StoreValue {
  core: CoreStatus | null;
  coreError: string | null;
  reconnect: () => Promise<void>;

  instances: Instance[];
  instancesLoading: boolean;
  reloadInstances: () => Promise<void>;

  selectedInstanceId: string | null;
  selectInstance: (instanceId: string) => void;
  selectedInstance: Instance | null;

  accounts: Account[];
  activeAccount: Account | null;
  reloadAccounts: () => Promise<void>;

  runningInstanceIds: ReadonlySet<string>;
  refreshRunning: () => Promise<void>;
}

const StoreContext = createContext<StoreValue | null>(null);

export function StoreProvider({ children }: { children: ReactNode }) {
  const [core, setCore] = useState<CoreStatus | null>(null);
  const [coreError, setCoreError] = useState<string | null>(null);
  const [instances, setInstances] = useState<Instance[]>([]);
  const [instancesLoading, setInstancesLoading] = useState(true);
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [selectedInstanceId, setSelectedInstanceId] = useState<string | null>(() => {
    try {
      return localStorage.getItem(SELECTED_INSTANCE_KEY);
    } catch {
      return null;
    }
  });
  const [runningIds, setRunningIds] = useState<ReadonlySet<string>>(new Set());
  const pollTimer = useRef<number | null>(null);

  const reconnect = useCallback(async () => {
    try {
      const status = await bootstrapCore();
      setCore(status);
      setCoreError(null);
    } catch (error) {
      setCoreError(String(error));
    }
  }, []);

  const reloadInstances = useCallback(async () => {
    setInstancesLoading(true);
    try {
      const list = await listInstances();
      setInstances(list);
      // 已安装的版本：如果最近玩过但没有选中实例，自动选「最近游玩」
      setSelectedInstanceId((current) => {
        if (current && list.some((item) => item.instanceId === current)) return current;
        const sorted = [...list].sort((a, b) => b.lastPlayedAtMs - a.lastPlayedAtMs);
        return sorted[0]?.instanceId ?? null;
      });
    } catch {
      setInstances([]);
    } finally {
      setInstancesLoading(false);
    }
  }, []);

  const reloadAccounts = useCallback(async () => {
    try {
      setAccounts(await listAccounts());
    } catch {
      setAccounts([]);
    }
  }, []);

  const refreshRunning = useCallback(async () => {
    try {
      const games = await listRunningGames();
      setRunningIds(new Set(games.filter((game) => game.running).map((game) => game.instanceId)));
      // 同步实例列表上的运行徽标（不整体重拉，避免覆盖编辑中的状态）
      setInstances((current) =>
        current.map((instance) => ({
          ...instance,
          isRunning: games.some((game) => game.instanceId === instance.instanceId && game.running),
        })),
      );
    } catch {
      // Core 未连接时静默
    }
  }, []);

  const selectInstance = useCallback((instanceId: string) => {
    setSelectedInstanceId(instanceId);
    try {
      localStorage.setItem(SELECTED_INSTANCE_KEY, instanceId);
    } catch {
      // 忽略持久化失败
    }
  }, []);

  // 首次连接 + 初始加载
  useEffect(() => {
    void (async () => {
      await reconnect();
      await Promise.all([reloadInstances(), reloadAccounts(), refreshRunning()]);
    })();
  }, [reconnect, reloadInstances, reloadAccounts, refreshRunning]);

  // 运行态轮询（4s；Core 断开时跳过）
  useEffect(() => {
    if (!core?.running) return;
    pollTimer.current = window.setInterval(() => void refreshRunning(), 4000);
    return () => {
      if (pollTimer.current !== null) window.clearInterval(pollTimer.current);
      pollTimer.current = null;
    };
  }, [core?.running, refreshRunning]);

  const selectedInstance = useMemo(
    () => instances.find((instance) => instance.instanceId === selectedInstanceId) ?? null,
    [instances, selectedInstanceId],
  );

  const activeAccount = useMemo(
    () => accounts.find((account) => account.isActive) ?? null,
    [accounts],
  );

  const value = useMemo<StoreValue>(
    () => ({
      core,
      coreError,
      reconnect,
      instances,
      instancesLoading,
      reloadInstances,
      selectedInstanceId,
      selectInstance,
      selectedInstance,
      accounts,
      activeAccount,
      reloadAccounts,
      runningInstanceIds: runningIds,
      refreshRunning,
    }),
    [
      core,
      coreError,
      reconnect,
      instances,
      instancesLoading,
      reloadInstances,
      selectedInstanceId,
      selectInstance,
      selectedInstance,
      accounts,
      activeAccount,
      reloadAccounts,
      runningIds,
      refreshRunning,
    ],
  );

  return <StoreContext.Provider value={value}>{children}</StoreContext.Provider>;
}

export function useStore(): StoreValue {
  const value = useContext(StoreContext);
  if (!value) throw new Error("useStore 必须在 StoreProvider 内使用");
  return value;
}
