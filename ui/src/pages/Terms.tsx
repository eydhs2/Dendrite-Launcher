import { useState } from "react";
import { PageShell } from "../design";
import { t } from "../i18n";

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
        {t("terms.pleaseReadTheseTermsIn")}
      </p>

      <h2>{t("terms.1WhatTheSoftwareIs")}</h2>
      <p>
        {t("terms.theSoftwareIsA")}<strong>{t("terms.localLauncherTool")}</strong>{t("terms.usedToHelpYouDownload")}
      </p>
      <ul>
        <li>
          {t("terms.theSoftware")}<strong>{t("terms.doesNotProvideDistributeOr")}</strong>{t("terms.theClientLibrariesAndAssets")}
        </li>
        <li>
          {t("terms.theSoftwareLikewiseDoesNot")}
        </li>
        <li>{t("terms.allGameFilesModsAnd")}</li>
        <li>{t("terms.theSoftwareContainsNoTelemetry")}</li>
      </ul>

      <h2>{t("terms.2RelationshipWithMojangStudios")}</h2>
      <p>
        {t("terms.theSoftwareIs")}<strong>{t("terms.thirdPartyUnofficialSoftware")}</strong>{t("terms.withNoAffiliationAuthorizationSponsorship")}
        <strong>{t("terms.text")}</strong>{t("terms.minecraftAndTheRelatedTrademarks")}
      </p>
      <p>{t("terms.usingTheSoftware")}<strong>{t("terms.doesNotMean")}</strong>{t("terms.youHaveObtainedAValid")}</p>

      <h2>{t("terms.3GenuineAccountsAndThe")}</h2>
      <ul>
        <li>
          {t("terms.youMustOwnAValid")}<strong>{t("terms.complyWithTheMinecraftEnd")}</strong>{t("terms.onYourOwnTheSoftware")}
        </li>
        <li>
          {t("terms.offlineAccountsAreMeantFor")}
        </li>
        <li>
          {t("terms.ifYourRegionAccountType")}
        </li>
      </ul>

      <h2>{t("terms.4ThirdPartyContentMods")}</h2>
      <p>
        {t("terms.the")}<strong>{t("terms.copyrightAndResponsibilityForThis")}</strong>{t("terms.theSoftwareOnlyDownloadsFiles")}
      </p>
      <ul>
        <li>
          <strong>
            {t("terms.installingThirdPartyModsOr")}
          </strong>
          {t("terms.crashDiagnosisInTheSoftware")}<strong>{t("terms.notFindingsOrGuarantees")}</strong>{t("common.punctPeriod")}
        </li>
        <li>
          <strong>{t("terms.usingThirdPartyModsTo")}</strong>{t("terms.whetherAndWhatToUse")}
        </li>
        <li>{t("terms.respectTheLicensesDeclaredBy")}</li>
      </ul>

      <h2>{t("terms.5AccountDataAndLocal")}</h2>
      <ul>
        <li>
          {t("terms.accountInformationAndTokensAre")}
        </li>
        <li>{t("terms.tokenExpiryRevocationAndRisk")}</li>
        <li>
          {t("terms.backUpYourConfigDirectory")}<code>vault.key</code>{t("terms.invalidatesSavedTokensTheAccount")}
        </li>
      </ul>

      <h2>{t("terms.6NoWarrantyAndLimitation")}</h2>
      <p>
        {t("terms.theSoftwareIsProvided")}<strong>{t("terms.asIs")}</strong>{t("terms.withoutAnyExpressOrImplied")}
      </p>
      <p>
        {t("terms.toTheMaximumExtentPermitted")}
      </p>

      <h2>{t("terms.7BottomLineTheFollowing")}</h2>
      <ol>
        <li>{t("terms.usingTheSoftwareToDistribute")}</li>
        <li>{t("terms.sellingTheSoftwareIncludingModified")}</li>
        <li>{t("terms.republishingTheSoftwareAfterRemoving")}</li>
        <li>{t("terms.usingTheSoftwareToAttack")}</li>
        <li>{t("terms.repackagingThirdPartyModsInto")}</li>
      </ol>
      <p>
        {t("terms.violatingAnyOfTheAbove")}
      </p>

      <h2>{t("terms.8LicenseChangesAndEffectiveness")}</h2>
      <ul>
        <li>
          {t("terms.theSoftwareSSourceCode")} <strong>GNU Affero General Public License v3.0</strong> {t("terms.seeAboutOpenSourceLicense")}
        </li>
        <li>{t("terms.materialChangesToTheseTerms")}</li>
        <li>{t("terms.yourConsentRecordIsStored")}</li>
      </ul>

      <p className="terms-doc-footer">
        {t("terms.theseTermsAreProductUsage")}
      </p>
    </article>
  );
}

/**
 * 「服务条款」页：只用来重读，不再重复同意流程（已同意就显示时间）。
 *
 * 首次启动的同意流程在 `ui/src/onboarding/**`（M6b 3 步引导）：条款正文仍由
 * `TermsDocument` 提供，两边共用同一份文案，避免漂移。
 */
export default function Terms() {
  const [acceptedAt] = useState(readTermsAccepted);
  return (
    <PageShell
      className="terms-page"
      title={t("terms.dendriteLauncherTermsOfService")}
      subtitle={t("terms.versionCoversTheLauncherItself", { TERMS_VERSION: TERMS_VERSION })}
    >
      <TermsDocument />
      <p className="terms-accepted">
        {acceptedAt
          ? t("terms.agreedTheRecordIsStored", { value: acceptedAt.split("@")[1] ?? acceptedAt })
          : t("terms.noConsentRecordedYetThe")}
      </p>
    </PageShell>
  );
}
