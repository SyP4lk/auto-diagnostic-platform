# Первый push в GitHub

Репозиторий:
`https://github.com/SyP4lk/auto-diagnostic-platform`

Откройте PowerShell в корне этой папки и выполните:

```powershell
git init
git branch -M main
git remote add origin https://github.com/SyP4lk/auto-diagnostic-platform.git
git add .
git status
git commit -m "Initial commit: AutoDiag 0.4.0-alpha1"
git push -u origin main
```

Перед `git commit` команда `git status` должна показывать только исходники, документацию и sample-файлы. Не должны попадать `local.properties`, `.env`, ключи подписи, `.idea`, `.gradle` и `app/build`.

Если Git запросит авторизацию, войдите в аккаунт `SyP4lk` через открывшееся окно Git Credential Manager.
