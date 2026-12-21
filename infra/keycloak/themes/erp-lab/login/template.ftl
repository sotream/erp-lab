<#-- erp-lab login layout, edited from the Keycloak 26.4.0 base theme template.ftl. Re-diff it when Keycloak is bumped.
     No script and no PatternFly: the only files it links are the app's tokens, fonts, base styles and css/erp-lab.css
     (design D7 of the harden-sign-in change). stylesCommon is not used because it resolves to common/keycloak. -->
<#macro registrationLayout bodyClass="" displayInfo=false displayMessage=true displayRequiredFields=false>
<#assign common = url.resourcesCommonPath?replace('/common/keycloak', '/common/erp-lab')>
<!DOCTYPE html>
<html lang="${lang}"<#if realm.internationalizationEnabled> dir="${(locale.rtl)?then('rtl','ltr')}"</#if>>

<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${msg("loginTitle",(realm.displayName!''))}</title>
    <link href="${common}/tokens.css" rel="stylesheet" />
    <link href="${common}/fonts.css" rel="stylesheet" />
    <link href="${common}/base.css" rel="stylesheet" />
    <#if properties.styles?has_content>
        <#list properties.styles?split(' ') as style>
            <link href="${url.resourcesPath}/${style}" rel="stylesheet" />
        </#list>
    </#if>
</head>

<body data-page-id="login-${pageId}">
<div class="erp-login">
    <header class="erp-brand">
        <svg viewBox="0 0 64 64" class="logo" aria-hidden="true" focusable="false"><path fill="currentColor" fill-rule="evenodd" d="M23 13a19 19 0 1 0 13.4 32.5l-5-5A12 12 0 0 1 11.6 35.5H44v6h6.5v-4H56v4h6v-10H41.8A19 19 0 0 0 23 13Zm0 7a12 12 0 0 1 11.4 8.5H11.6A12 12 0 0 1 23 20Z"/></svg>
        <span class="erp-wordmark">erp-lab</span>
    </header>
    <main class="erp-card">
        <#if !(auth?has_content && auth.showUsername() && !auth.showResetCredentials())>
            <#if displayRequiredFields>
                <p class="erp-required"><span aria-hidden="true">*</span> ${msg("requiredFields")}</p>
            </#if>
            <h1 id="kc-page-title"><#nested "header"></h1>
        <#else>
            <#nested "show-username">
            <p id="kc-username" class="erp-attempted">
                <span id="kc-attempted-username">${auth.attemptedUsername}</span>
                <a id="reset-login" href="${url.loginRestartFlowUrl}">${msg("restartLoginTooltip")}</a>
            </p>
        </#if>

        <#if displayMessage && message?has_content && (message.type != 'warning' || !isAppInitiatedAction??)>
            <div class="erp-message erp-message-${message.type}" <#if message.type = 'error'>role="alert"<#else>role="status"</#if>>
                ${kcSanitize(message.summary)?no_esc}
            </div>
        </#if>

        <#nested "form">

        <#if auth?has_content && auth.showTryAnotherWayLink()>
            <form id="kc-select-try-another-way-form" action="${url.loginAction}" method="post">
                <input type="hidden" name="tryAnotherWay" value="on"/>
                <button type="submit" id="try-another-way" class="erp-link">${msg("doTryAnotherWay")}</button>
            </form>
        </#if>

        <#nested "socialProviders">

        <#if displayInfo>
            <div id="kc-info"><#nested "info"></div>
        </#if>
    </main>
</div>
</body>
</html>
</#macro>
