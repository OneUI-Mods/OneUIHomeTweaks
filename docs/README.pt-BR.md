# One UI Home Tweaks

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · Português (Brasil) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Módulo Vector / LSPosed para personalizar o Samsung One UI Home. Ajuste cores de rótulos na tela inicial e na gaveta de aplicativos, Recentes, integração com papéis de parede animados, tema do painel de volume e dimensões do Painel Rápido.

Obtenha o APK de lançamento assinado mais recente pelo [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) ou [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest).

Requer um Samsung Galaxy `arm64-v8a` com Android 15 (API 35) ou superior. Em dispositivos compatíveis com Android 15 e 16, estão disponíveis a animação de desbloqueio da tela inicial, notificações de página para papéis de parede animados e data à esquerda do relógio (o Android 16 também suporta animação do papel de parede ao desbloquear); os demais recursos exigem Android 17 ou superior.

Para os nomes dos apps e o Finder na parte inferior, o módulo analisa o brilho do fundo logo atrás de cada rótulo e escolhe texto preto ou branco individualmente na mesma página. Não altera a barra de status. Desde a versão 0.21.52, os efeitos de vidro foram movidos para o [Galaxy Glass Tools](https://github.com/OneUI-Mods/GalaxyGlassTools). No Android 17+, oferece ainda **Preferir 120 Hz ao tocar**, animações mais leves, liberação de cache ocioso e retenção de memória da tela inicial e Recentes (melhorias iniciais nas [notas da 0.21.235](releases/0.21.235.md)).

## Organização das configurações

A interface Material 3 reúne todos os recursos em quatro abas:

| Aba | O que configurar |
|---|---|
| Início | **Cores de rótulos e papel de parede**, **Animações e comportamento** (retorno à pasta, pular desfoque ao voltar, desbloqueio), **Recentes** (prévia ao vivo e foco), **DIY Home** (alinhamento, salvamento e diagnóstico), **Memória e cache** (limite de capturas recentes de 2–20, padrão 5) |
| Aparência | **Layout do Painel Rápido**, atalho para o Galaxy Glass Tools, **System UI** (painel de volume, posição da data, 120 Hz) e prévia em **Papel de parede e estilo** |
| Status | Verificação de cada alvo e acesso root |
| Configurações | Tema, **Material You**, idioma, reiniciar/atualizar alvos, redefinir proteção contra falhas, licenças e ajuda |

## Idiomas suportados

A interface oferece suporte a **10 idiomas**:

- English (`en`), 日本語 (`ja`), 한국어 (`ko`), 简体中文 (`zh-CN`), 繁體中文 (`zh-TW`), Русский (`ru`), Português (Brasil) (`pt-BR`), Bahasa Indonesia (`id`), Türkçe (`tr`) e Español (`es`).

Por padrão segue o idioma do dispositivo. Você pode alterar apenas o idioma deste app pelo seletor interno **Configurações → Idioma** ou em **Configurações → Aplicativos → One UI Home Tweaks → Idioma** no Android 13+.

## Principais recursos

| Recurso | Comportamento |
|---|---|
| Rótulos da tela inicial, Finder e gaveta | Análise automática por rótulo / automática do papel de parede / preto / branco / padrão One UI; na gaveta, padrão, preto ou branco |
| Manter ícones próximos visíveis e pular desfoque ao voltar | Corrige ocultação indevida de ícones no Home Up (ativo por padrão); remove o desfoque de ícones/widgets mantendo o do papel de parede (desativado por padrão) |
| Último app ao vivo e foco nos Recentes | Exibição ao vivo experimental do último app em gestos no Android 17; controle de perda de foco (suprimir requer retenção de foco no MultiStar, sem precisar adicionar jogos ao escopo) |
| Ocultar Circule para Pesquisar e barra de gestos | Oculta apenas a tarefa dedicada de pesquisa (padrão ON) e a barra de gestos nos Recentes sem afetar 3 botões |
| Alinhamento e proteção no DIY Home | Alinha apps e pastas à grade mantendo widgets/adesivos livres, salva layout, evita sobreposição com widgets e protege contra rotação com logs diagnósticos |
| Retorno à pasta e papéis de parede animados | Escolha se o gesto para cima retorna à pasta; notificações de página (incluindo Home Up freestyle), prévia ao vivo e trava vertical para MultiplePictureWallpaper |
| Painel Rápido, painel de volume e data | Fundo compartilhado estilo Android 16 e ajuste de barras/botões (25–200%), tema do painel de volume (incluindo Sound Assistant) e data à esquerda do relógio |

## Requisitos e instalação

- Samsung Galaxy `arm64-v8a` com Android 15 (`minSdk 35`) ou superior (`targetSdk 37`; conjunto completo no Android 17 / One UI 9+).
- Ambiente Xposed com suporte a libxposed API 102 (como Vector; legacy API 82 não é suportado).
- Acesso root existente para recarregar processos ou redefinir a proteção contra falhas. Ao migrar do One UI Live Colors, veja o [guia de migração (japonês)](package-migration.md).

1. Instale o APK assinado pelo [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) ou [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest).
2. Ative o módulo no Vector e marque apenas os alvos necessários:
   - **One UI Home** (`com.sec.android.app.launcher`): desbloqueio, pular desfoque, 120 Hz (Início), cores de rótulos, páginas de papel de parede, DIY Home, Recentes ao vivo e ocultar barra
   - **System UI** (`com.android.systemui`): Painel Rápido, painel de volume, data à esquerda do relógio, 120 Hz (painel de notificações)
   - **Papel de parede e estilo** (`com.samsung.android.app.dressroom`): prévia de papel de parede animado
   - **MultiplePictureWallpaper** (`jp.kamesan.android.multiple_picture_wallpaper_2`): trava em retrato e correções de rotação (opcional)
   - **Sistema Android** (`system`): foco nos Recentes, manutenção em memória de Início/Recentes e limite de miniaturas (detalhes em [design e limites (japonês)](recents-focus.md))
3. Recarregue os alvos em **Configurações → Reiniciar ou atualizar alvos** e confirme em **Status**.

As builds de release usam somente `arm64-v8a`, R8, perfis DexKit divididos por recurso e `localeFilters` para os 10 idiomas suportados. Escalas de animação, áudio por app e otimização da lista de apps estão no [Galaxy Settings Tools](https://github.com/OneUI-Mods/GalaxySettingsTools).

## Solução de problemas e licença

Em falhas repetidas na inicialização, `CrashGuard` e `SystemServerCrashGuard` pausam os hooks do alvo afetado (ignorando ANRs em segundo plano) e são redefinidos em atualizações ou em **Configurações → Proteção contra falhas → Redefinir proteção contra falhas**. Relate problemas em [Issues](https://github.com/OneUI-Mods/OneUIHomeTweaks/issues).

Código original sob a [MIT License](../LICENSE); licenças de terceiros em [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) e em **Configurações → Licenças**.

## Apoie o desenvolvimento

Se este projeto é útil para você, considere apoiar meu trabalho pelo [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoie o desenvolvimento](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
