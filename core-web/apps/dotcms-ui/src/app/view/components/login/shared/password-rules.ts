// Mirror passwords.regexptoolkit.pattern only when the server confirms the default policy.
export const PASSWORD_RULES = [
    { key: 'reset-password.rule.length', pattern: /^.{15,64}$/ },
    { key: 'reset-password.rule.ascii', pattern: /^[ -~]+$/ },
    { key: 'reset-password.rule.uppercase', pattern: /[A-Z]/ },
    { key: 'reset-password.rule.lowercase', pattern: /[a-z]/ },
    { key: 'reset-password.rule.number', pattern: /[0-9]/ },
    { key: 'reset-password.rule.special', pattern: /(?=[!-~])[^A-Za-z0-9]/ }
];
