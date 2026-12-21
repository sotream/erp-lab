<#-- erp-lab login form, edited from the Keycloak 26.4.0 base theme login.ftl: visible labels, one alert that both
     fields point at, no script (so no password toggle), no remember-me, reset or registration links. -->
<#import "template.ftl" as layout>
<@layout.registrationLayout displayMessage=!messagesPerField.existsError('username','password'); section>
    <#if section = "header">
        ${msg("loginAccountTitle")}
    <#elseif section = "form">
        <#assign invalid = messagesPerField.existsError('username','password')>
        <#if realm.password>
            <form id="kc-form-login" action="${url.loginAction}" method="post">
                <#if invalid>
                    <div id="input-error" class="erp-message erp-message-error" role="alert">${kcSanitize(messagesPerField.getFirstError('username','password'))?no_esc}</div>
                </#if>
                <#if !usernameHidden??>
                    <div class="erp-field">
                        <label for="username"><#if !realm.loginWithEmailAllowed>${msg("username")}<#elseif !realm.registrationEmailAsUsername>${msg("usernameOrEmail")}<#else>${msg("email")}</#if></label>
                        <input id="username" name="username" value="${(login.username!'')}" type="text" autofocus
                               autocomplete="username" dir="ltr"
                               <#if invalid>aria-invalid="true" aria-describedby="input-error"</#if> />
                    </div>
                </#if>
                <div class="erp-field">
                    <label for="password">${msg("password")}</label>
                    <input id="password" name="password" type="password" autocomplete="current-password" dir="ltr"
                           <#if usernameHidden??>autofocus</#if>
                           <#if invalid>aria-invalid="true" aria-describedby="input-error"</#if> />
                </div>
                <input type="hidden" id="id-hidden-input" name="credentialId" <#if auth.selectedCredential?has_content>value="${auth.selectedCredential}"</#if>/>
                <input class="erp-button" name="login" id="kc-login" type="submit" value="${msg("doLogIn")}"/>
            </form>
        </#if>
    </#if>
</@layout.registrationLayout>
