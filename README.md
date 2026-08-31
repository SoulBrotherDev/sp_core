# sp_core

![Version](https://img.shields.io/badge/version-1.2.0-e7b83c) ![Paper](https://img.shields.io/badge/Paper_API-26.2-18c8ff) ![Java](https://img.shields.io/badge/Java-25-ef4444) ![Soul Project](https://img.shields.io/badge/Soul_Project-SP_Framework-black)

Plugin Minecraft server-side desenvolvido pela **Soul Project** e integrado na **SP Survival Framework 1.2.0**.

## Português

Núcleo obrigatório, API comum, identidade, registo de módulos e persistência local/MariaDB com shadow local.

## English

Required core, shared API, identity, module registry and local/MariaDB persistence with local shadow.

## Compatibilidade / Compatibility

- **Versão / Version:** 1.2.0
- **Servidor / Server:** Paper API 26.2
- **Java:** 25
- **Execução / Runtime:** apenas no servidor / server-side only
- **Dependências / Dependencies:** Nenhuma / None
- **Comandos principais / Main commands:** `/spcore`

## Instalação / Installation

1. Desliga o servidor corretamente com `stop` / Stop the server cleanly with `stop`.
2. Descarrega **[sp_core.jar](https://github.com/SoulBrotherDev/sp_core/releases/download/v1.2.0/sp_core.jar)**.
3. Copia o JAR para a pasta `plugins/` / Copy the JAR into `plugins/`.
4. Instala também as dependências indicadas acima / Install the dependencies listed above.
5. Arranca o servidor uma vez para gerar a configuração / Start once to generate configuration.
6. Revê os ficheiros em `plugins/sp_core/` e reinicia / Review files in `plugins/sp_core/` and restart.

> A stack completa foi desenhada para funcionar em conjunto. Para uma instalação integral, usa os 23 módulos `sp_*` da mesma versão.
>
> The full stack was designed to work together. For a complete installation, use all 23 `sp_*` modules from the same version.

## Download

- **JAR pronto / Ready-to-use JAR:** [sp_core v1.2.0](https://github.com/SoulBrotherDev/sp_core/releases/download/v1.2.0/sp_core.jar)
- **Todas as versões / All releases:** [https://github.com/SoulBrotherDev/sp_core/releases](https://github.com/SoulBrotherDev/sp_core/releases)

## Código-fonte / Source code

O código-fonte do módulo encontra-se em `src/main`. Este repositório representa um módulo do projeto Gradle multi-module **SP Survival Framework**.

The module source is available under `src/main`. This repository represents one module of the multi-module **SP Survival Framework** Gradle project.

## Segurança / Security

Nunca publiques ficheiros de produção com passwords, tokens, webhooks ou credenciais MariaDB.

Never publish production files containing passwords, tokens, webhooks or MariaDB credentials.

---

**Soul Project — Projeto. Código. Comunidade. Evolução.**
