import { useEffect, useState } from "react";
import { PageShell } from "../design";
import { Button } from "../ui";

/**
 * Dendrite Launcher 服务条款（**连续文档**）。
 *
 * 为什么不拆成一堆卡片：条款是给人从头读到尾的文本，卡片化会把上下文切碎，
 * 看起来像功能清单。这里是一篇有层级标题、有编号、有排版的文档；页面骨架仍由
 * PageShell 提供（唯一的 h1），文档自身只写阅读排版（行宽 ≤ 72ch、行高 1.75）。
 *
 * 三条原则：如实（做什么、不做什么）、可读（一句话能说清就不写两行）、
 * 底线明确（禁止项不解释、不留缝）。
 *
 * 注意：这是「启动器」的条款，不替代 Minecraft EULA。
 */

export const TERMS_STORAGE_KEY = "dendrite.terms.accepted";
export const TERMS_VERSION = "2026-11-01";

export function readTermsAccepted(): string {
  try {
    return localStorage.getItem(TERMS_STORAGE_KEY) ?? "";
  } catch {
    return "";
  }
}

export function acceptTerms(): string {
  const stamp = new Date().toISOString().slice(0, 19).replace("T", " ");
  const value = `${TERMS_VERSION}@${stamp}`;
  try {
    localStorage.setItem(TERMS_STORAGE_KEY, value);
  } catch {
    // 隐私模式写不进去也不影响阅读
  }
  return value;
}

/** 服务条款正文：初次启动弹窗与「服务条款」页共用同一份，避免两处文案漂移。 */
export function TermsDocument() {
  return (
    <article className="terms-doc selectable">
      <p>
        在使用 Dendrite Launcher（下称「本软件」）之前，请完整阅读本条款。你安装、启动或以任何方式使用
        本软件，即表示你已阅读并同意下列全部内容。若不同意，请停止使用并删除本软件。
      </p>

      <h2>§1 本软件是什么</h2>
      <p>
        本软件是一个<strong>本地启动器工具</strong>，用途是帮助你在自己的电脑上下载、安装、启动和整理
        Minecraft 及其加载器、模组与整合包。
      </p>
      <ul>
        <li>
          本软件<strong>不提供、不分发、不缓存任何 Minecraft 游戏本体文件</strong>。客户端主程序、库文件与
          资源文件均在你运行时从 Mojang 官方渠道或其公开镜像下载，并逐个校验哈希。
        </li>
        <li>
          本软件同样不分发加载器（Fabric / Quilt / Forge / NeoForge 等）、模组、光影与整合包内容；
          它们一律从各自官方来源下载。
        </li>
        <li>所有游戏文件、模组与存档都保存在你自己的设备上。我们不运营任何为你托管游戏内容的服务器。</li>
        <li>本软件不含任何遥测、统计或广告组件，不会自动上传你的日志、账号或使用数据。</li>
      </ul>

      <h2>§2 与 Mojang Studios / Microsoft 的关系</h2>
      <p>
        本软件是<strong>第三方非官方软件</strong>，与 Mojang Studios、Microsoft 及其关联公司
        <strong>没有任何隶属、授权、赞助或背书关系</strong>。「Minecraft」「我的世界」及相关商标、
        名称与美术素材的权利归其各自所有者，本软件仅作描述性引用。
      </p>
      <p>使用本软件<strong>不代表</strong>你已取得 Minecraft 的合法使用权或任何官方认可。</p>

      <h2>§3 正版账号与游戏 EULA</h2>
      <ul>
        <li>
          你需要自行拥有合法的 Minecraft 账号，并<strong>自行遵守 Minecraft 最终用户许可协议（EULA）</strong>。
          本软件不代为同意、不代为解释该协议。
        </li>
        <li>
          离线账号模式仅用于单人游戏与你自己的存档。以离线身份连接他人服务器是否合规，由你与该服务器
          自行判断，本软件不为此背书。
        </li>
        <li>
          若你所在地区、账号类型或平台规则对自动登录、令牌缓存有额外限制，需你自行确认并承担合规责任。
        </li>
      </ul>

      <h2>§4 第三方内容（模组 / 整合包 / 加载器 / 光影）</h2>
      <p>
        这些内容的<strong>版权与责任归其作者</strong>。本软件只按你的指令下载文件并放到正确目录，
        不做内容审核，也不保证其正确性、安全性、合法性或与你的游戏版本兼容。
      </p>
      <ul>
        <li>
          <strong>
            安装第三方模组或光影可能导致游戏崩溃、存档损坏、性能下降或画面异常，相关责任由内容提供方与
            使用者承担。
          </strong>
          本软件的崩溃诊断只做基于日志的推测，给出的是可能原因与建议，<strong>不是结论或保证</strong>。
        </li>
        <li>
          <strong>使用第三方模组连接服务器可能导致账号或 IP 被封禁</strong>；是否使用、使用哪些内容，
          由你自行决定并承担后果。
        </li>
        <li>请遵守内容作者标注的许可证，特别是禁止二次分发、禁止商业使用的条款。</li>
      </ul>

      <h2>§5 账号数据与本地存储</h2>
      <ul>
        <li>
          账号信息与令牌只保存在你本机的配置目录，并使用 AES-256-GCM 加密（密钥同样保存在本机）。
          我们没有任何后端服务器接收你的凭据。
        </li>
        <li>令牌的失效、撤销与风控处置由 Microsoft 决定，由此导致的登录失败不属于本软件缺陷。</li>
        <li>
          请自行备份配置目录：丢失密钥文件（<code>vault.key</code>）会导致已保存令牌失效——
          账号仍在，但需要重新登录。
        </li>
      </ul>

      <h2>§6 无担保与责任限制</h2>
      <p>
        本软件按<strong>「现状」</strong>提供，不附带任何明示或默示的担保，包括但不限于对适销性、
        特定用途适用性与不侵权的担保。我们不保证本软件无错误、不中断，或兼容任意游戏版本、
        加载器与模组组合。
      </p>
      <p>
        在适用法律允许的最大范围内，作者与贡献者不对任何间接、附带、特殊或后果性损害承担责任，
        包括但不限于存档或数据丢失、账号封禁、设备损耗、利润与时间损失。若你所在司法辖区不允许
        排除上述部分担保或责任，则该部分在你不被允许的范围内无效，其余条款继续适用。
      </p>

      <h2>§7 底线：以下行为明确禁止</h2>
      <ol>
        <li>使用本软件分发、传播或协助获取盗版游戏本体、破解补丁或绕过正版校验的工具；</li>
        <li>将本软件（含修改版）作为商品打包售卖、捆绑销售，或用于必须付费才能使用的服务；</li>
        <li>移除或隐藏本软件的版权、许可证与来源声明后进行二次发布；</li>
        <li>使用本软件攻击他人服务器、绕过服务器访问控制，或采集他人账号信息；</li>
        <li>将第三方模组内容重新打包为整合包分发，从而违反其作者的许可证。</li>
      </ol>
      <p>
        违反上述任一条款即构成对本条款的实质性违反，作者有权拒绝提供支持，并保留追究相应责任的权利。
      </p>

      <h2>§8 许可证、变更与生效</h2>
      <ul>
        <li>
          本软件的源代码以 <strong>GNU Affero General Public License v3.0</strong> 发布
          （全文见「关于 → 开源许可」）。该许可证与本条款并存；两者冲突时，以许可证为准。
        </li>
        <li>本条款的实质性变更会记录在发行说明中。继续使用新版本即视为接受更新后的条款。</li>
        <li>你的同意记录只保存在本机（localStorage），不会上传。</li>
      </ul>

      <p className="terms-doc-footer">
        本条款为产品使用说明与责任划分文本，不构成法律意见。若你对条款有疑问，请咨询专业人士；
        若不同意，请停止使用并删除本软件。
      </p>
    </article>
  );
}

/** 初次启动的同意门槛：未同意前遮盖整个界面，只能读条款或同意。 */
export function TermsGate({ onAccepted }: { onAccepted: () => void }) {
  const [scrolledToEnd, setScrolledToEnd] = useState(false);
  const [checked, setChecked] = useState(false);

  // 门槛不能用 useSnackbar：它可能渲染在 Provider 之外，一旦抛错整页空白。
  // Esc 也不该关掉（这是必须同意才能进的门），这里只阻止默认的"按 Esc 无反应"观感。
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") event.preventDefault();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  return (
    <div className="terms-gate" role="dialog" aria-modal="true" aria-label="Dendrite Launcher 服务条款">
      <div className="terms-gate-panel">
        <header className="terms-gate-head">
          <h2 className="terms-gate-title">Dendrite Launcher 服务条款</h2>
          <p className="terms-gate-meta">
            版本 {TERMS_VERSION} · 仅适用于本启动器本体，不替代 Minecraft 最终用户许可协议（EULA）
          </p>
        </header>
        <div
          className="terms-gate-body scrollbar-slim"
          onScroll={(event) => {
            const el = event.currentTarget;
            if (el.scrollTop + el.clientHeight >= el.scrollHeight - 24) {
              setScrolledToEnd(true);
            }
          }}
        >
          <TermsDocument />
        </div>

        <footer className="terms-gate-foot">
          <label className="terms-gate-check">
            <input
              type="checkbox"
              disabled={!scrolledToEnd}
              checked={checked}
              onChange={(event) => setChecked(event.target.checked)}
            />
            <span>
              我已阅读并同意《Dendrite Launcher 服务条款》，并理解 Minecraft 的使用以官方 EULA 为准。
              {!scrolledToEnd && <em>（请先滚动到条款末尾）</em>}
            </span>
          </label>
          <Button
            icon="check"
            disabled={!checked}
            onClick={() => {
              acceptTerms();
              onAccepted();
            }}
          >
            同意并继续
          </Button>
        </footer>
      </div>
    </div>
  );
}

/** 「服务条款」页：只用来重读，不再重复同意流程（已同意就显示时间）。 */
export default function Terms() {
  const [acceptedAt] = useState(readTermsAccepted);
  return (
    <PageShell
      className="terms-page"
      title="Dendrite Launcher 服务条款"
      subtitle={`版本 ${TERMS_VERSION} · 仅适用于本启动器本体，不替代 Minecraft 最终用户许可协议（EULA）`}
    >
      <TermsDocument />
      <p className="terms-accepted">
        {acceptedAt
          ? `已同意（${acceptedAt.split("@")[1] ?? acceptedAt}），记录仅保存在本机。`
          : "尚未记录同意状态——下次启动会再次显示条款。"}
      </p>
    </PageShell>
  );
}
