# App Battery Tools

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/app-battery-tools?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/app-battery-tools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/app-battery-tools/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/app-battery-tools/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/app-battery-tools?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/app-battery-tools/releases/latest)
![Android 15+](https://img.shields.io/badge/Android-15%2B-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | **Português (BR)** | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | [Español](README.es.md)

A instalação requer um dispositivo `arm64-v8a` executando Android 15 (API 35) ou posterior.

Um módulo Vector / Xposed que reduz o consumo desnecessário de bateria e memória em aplicativos selecionados. O App Battery Tools `v0.9.28` oferece suporte ao Android 15 a 17 (targetSdk 37), libxposed API 102 e localização completa em 10 idiomas.

Você pode instalar ou atualizar a versão estável pelo [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) ou pelo [GitHub Releases](https://github.com/OneUI-Mods/app-battery-tools/releases/latest).

## Inicialização automática após a inicialização do dispositivo

A inicialização automática após a inicialização do dispositivo pode ser ativada ou desativada nas configurações. O padrão é ativado quando nenhuma escolha foi salva; uma escolha anterior de desativação é preservada. A inicialização automática restaura apenas o comportamento já configurado e não sobrescreve a chave geral, permissões ou restrições do estado bloqueado. A chave fica na aba **Sobre**. Mesmo desativada, a preparação sob demanda continua disponível quando um aplicativo compatível é aberto. A preparação dos dados de configuração aguarda o primeiro desbloqueio e não adiciona nenhum serviço residente nem verificação periódica.

## Primeiro desbloqueio após a inicialização

A inicialização de hooks que precisam de configurações ou resultados de análise em cache aguarda o primeiro desbloqueio do usuário após a inicialização do dispositivo. Um bloqueio de tela comum posterior não repete a inicialização. O comportamento existente de economia de energia e segurança com a tela desligada é preservado. A entrega do desbloqueio é orientada a eventos, sem polling nem novos serviços residentes.

## Recursos compatíveis (43 apps e componentes)

| Aplicativo ou componente | Comportamento alternável de forma independente |
| --- | --- |
| Ajuste de tela Samsung | Permite que uma thread de espera dedicada fique ociosa após o uso da câmera, sem depender da coleta de lixo (GC) |
| Vincular ao Windows | Compartilha o banco de dados de beacons, libera clientes atrasados após falhas de handoff, libera threads Nano e sockets UDP deixados abertos após desconexão, limpa candidatos não utilizados, bloqueia tarefas de diagnóstico, armazena em cache o status do modo Dois Telefones e verificações de recursos Samsung MDX, e limita varreduras completas do armazenamento externo |
| Keikyu App (京急アプリ) | Interrompe os dois alarmes periódicos do SDK de marketing usados para verificar alterações de permissão e reagendar alarmes |
| Home Assistant | Solicita atualizações de localização em segundo plano a cada 5 minutos (mínimo de 1 minuto) com deslocamento mínimo de 50 m. O agrupamento pode atrasar as atualizações em até 15 minutos. Eventos de zona, modo de alta precisão e solicitações pontuais mantêm suas configurações originais |
| Govee Home | Interrompe a descoberta BLE enquanto desconectado do Wi-Fi e a retoma ao reconectar |
| Sesame (セサミ) | Pausa a busca BLE com o app oculto ou a tela apagada e, separadamente, sem Wi-Fi. O bloqueio permanente vale mesmo com o app visível (desativado por padrão). Libera os caches de GPU e de glifos 1,5 segundo após todas as janelas ficarem ocultas. Reduz para 16 px os espaços em branco de 500 px e 400 px nas telas de configuração dos dispositivos exibidas via web (ativado por padrão) |
| Earpiece EQ | Reutiliza cálculos para IDs de dispositivo de saída idênticos e expressões regulares de validação |
| ECOVACS HOME | Libera um bloqueio multicast dedicado após a parada do controlador Matter e o readquire quando reutilizado |
| Weathernews | Interrompe temporizadores periódicos obsoletos quando o WxBeacon2 é desativado ou seu intervalo é alterado |
| SmartThings | Devolve um bloqueio dedicado quando o início da descoberta mDNS é interrompido antes que a limpeza assuma a propriedade |
| Tapo | Devolve a referência de bloqueio adquirida por uma chamada de descoberta Matter quando a inicialização falha de forma síncrona |
| Simeji | Desativa o registro do monitor ANR de 500 ms do SDK de diagnóstico e libera GPU, glifos, buffers offscreen, caches de imagem não utilizados e heap nativo livre após ocultar o teclado (incluindo transições de IME baseadas em Insets) |
| Multiple Picture Wallpaper | Libera caches de GPU e heap nativo livre depois que todos os mecanismos de papel de parede permanecem ocultos por 4 segundos, e limpa memória temporária descartável de GPU e heap nativo livre após 5 segundos de ociosidade enquanto visível, sem afetar as texturas ativas do papel de parede |
| Dynamic Island (mtisland) | Carrega ícones de aplicativos apenas quando desenhados, limita o cache de imagens em memória a 16 MB e libera buffers temporários de GPU ociosos |
| Galaxy Store | Interrompe o vídeo do banner inicial e libera seus decodificadores quando a loja é ocultada; retoma pelo fluxo normal de reprodução da loja |
| LANDrop | Libera o bloqueio de descoberta após confirmar que o mecanismo Flutter proprietário foi encerrado |
| Continuity Service | Continua as solicitações restantes de parada BLE mesmo se algumas solicitações lançarem exceções |
| Digi Police | Suprime inicializações desnecessárias do serviço de posicionamento enquanto as notificações de área estão desativadas e libera os receptores do serviço ao encerrar |
| LINE | Bloqueia envios de logs, relatórios de uso e sincronizações periódicas de testes gratuitos e recomendações. Alarmes de chamadas e mensagens, backups de conversas, indexação de pesquisa e verificações de chaves de criptografia não são afetados |
| Otora Monitor | Reutiliza a lista de sessões de mídia por até 60 segundos com a tela desligada, 15 segundos em repouso ou 2 segundos durante a reprodução; alterações de sessão invalidam o cache imediatamente |
| MicroG (Morphe) | Com a tela ligada, agenda verificações de heartbeat com pelo menos 15 minutos de intervalo e novas tentativas com pelo menos 5 minutos. Com a tela desligada, aumenta esses mínimos para 30 e 15 minutos respectivamente e suprime despertares do dispositivo. Reconexões e notificações podem atrasar |
| Pasta Segura (MicroG) / SystemUI | Força a parada apenas do MicroG (Morphe) da Pasta Segura 4 segundos após todas as janelas da pasta ficarem ocultas ou 2,5 segundos após a tela apagar. Janelas visíveis em tela dividida ou pop-up mantêm o MicroG ativo. O MicroG do perfil principal (usuário 0) não é afetado. As notificações podem ser interrompidas até a próxima abertura de um app compatível. |
| DevCheck / SystemUI | Quando o DevCheck do usuário 0 fica oculto e em cache, o SystemUI força a parada do app após 15 segundos com a tela acesa ou 3 segundos com a tela apagada. O processo auxiliar do Shizuku também é encerrado. O app continua em execução enquanto o monitor flutuante ou um serviço estiver ativo. |
| Threads e Instagram | Atrasa envios de diagnóstico em pelo menos 6 horas e bloqueia tarefas de relatórios. No Instagram, também bloqueia o pré-carregamento de Reels e verificações periódicas selecionadas de push, além de limitar o reagendamento da mesma busca em segundo plano a uma vez a cada 2 horas |
| Samsung Health | Impede que alarmes selecionados de relatórios e sincronização acordem o dispositivo e os adia por pelo menos 4 horas com a tela desligada. Bloqueia processamento de logs, sugestões de hidratação, relatórios da tela inicial e atualizações de selos de alimentação e água. A contagem de passos e as tarefas de sincronização de dados de saúde permanecem ativadas |
| ChatGPT | Suprime novas solicitações de localização quando todas as atividades estão encerradas e limita relatórios. Os serviços de sessão remota permanecem em execução |
| Speedtest | Cancela relatórios em segundo plano e tarefas de análise já agendados, impede novos agendamentos e atrasa alarmes relacionados em pelo menos 6 horas |
| Reddit | Reduz despertares por alarmes em segundo plano e bloqueia análises, sincronização de experimentos e atualizações selecionadas de recomendações |
| X (Twitter) | Reduz despertares em segundo plano e bloqueia relatórios de uso, verificação de aplicativos instalados e limpeza de dados de análise. Limita o reagendamento da mesma tarefa a uma vez a cada 30 minutos quando oculto ou com a tela desligada |
| YouTube e YouTube (Morphe) | Bloqueia envios de diagnóstico, varreduras em segundo plano por dispositivos de reprodução e downloads de sugestões de pesquisa. Registro de notificações, vídeos offline e sincronização de configurações não são afetados |
| Limpeza de GPU e heap nativo em segundo plano (Sesame, LINE, Threads, Instagram, Samsung Health, ChatGPT, Speedtest, Reddit, X (Twitter), YouTube, YouTube (Morphe), Google, Samsung Capture, Configurações, MacroDroid, Samsung Email, ECOVACS HOME, SmartThings, Tapo, Home Assistant, Govee Home, Weathernews, Keikyu App) | Libera texturas de GPU não liberadas, caches de glifos, contextos de renderização ocultos e heap nativo Scudo livre 1,5 segundo depois que todas as janelas saem da tela (o Google também trata janelas de sobreposição ocultas) |
| OneDrive, UgreenConnect, Telegram, Nature Remo, GitHub, Google Photos, Muse | Os sete apps usam APIs do Android para limpar os caches de GPU e de glifos 1,5 segundo após todas as janelas ficarem ocultas. O Muse (`com.facebook.aura`) continua recebendo notificações do FCM. |

O DevCheck usa Pairip. No Vector, ative `com.android.systemui` e deixe `flar2.devcheck` fora do escopo. A opção vem ativada e reage a mudanças na importância do UID e no estado da tela. Antes de forçar a parada, o SystemUI confere novamente a configuração, o UID, sua importância e as tarefas visíveis. Quando o DevCheck é encerrado, o Shizuku ou o Sui encerra o processo auxiliar `flar2.devcheck:shzk`.

Para evitar conflitos com a proteção de inicialização do Govee, a preparação começa somente após o aplicativo concluir a inicialização. Descobertas já iniciadas antes desse ponto passam a ser afetadas a partir do próximo registro.

Ativar a restrição de Wi-Fi no Govee ou no Sesame pode impedir a descoberta de dispositivos BLE, o desbloqueio automático e funções semelhantes enquanto estiver usando apenas dados móveis. Conexões Bluetooth existentes não são desconectadas. Descobertas canceladas pelo aplicativo não são reiniciadas quando o Wi-Fi retorna.

Em dispositivos Samsung compatíveis, o Vincular ao Windows (Link to Windows) reutiliza cada verificação de recurso Samsung MDX por até 10 minutos no mesmo processo. Essa opção vem ativada por padrão e reduz consultas repetidas durante a inicialização e atualização. Alterações na disponibilidade de recursos podem levar até 10 minutos para aparecer. Solicitações com parâmetros extras e comandos que abrem a tela de atualização sempre são executados normalmente.

O Vincular ao Windows também pode reutilizar o status do modo Dois Telefones por 60 segundos e limitar varreduras completas do armazenamento externo a uma vez a cada 30 minutos por processo. Varreduras de arquivos individuais, subpastas ou múltiplos caminhos sempre são executadas normalmente. Conexões ativas, sincronização de notificações e intervalos de transferência de arquivos não são alterados.

Os intervalos de processamento de áudio e verificação de atividade do Earpiece EQ não são alterados. O bloqueio do ECOVACS só é liberado depois que a parada do controlador é confirmada; fechar a tela não encerra conexões Matter incondicionalmente.

A correção do Weathernews entra em vigor nas alterações de configuração do sensor após o carregamento dos hooks e não recupera temporizadores cujas referências já foram perdidas. O SDK de diagnóstico afetado no Simeji deixa de criar novos relatórios de ANR; digitação, conversão, temas e o tratamento de falhas do próprio Android permanecem inalterados.

A limpeza de GPU e heap nativo em segundo plano ocorre somente quando todas as janelas do aplicativo alvo estão ocultas. Áudio em segundo plano, Picture-in-Picture (PiP), notificações e estado do aplicativo permanecem intactos. O atraso de 1,5 segundo permite concluir a limpeza antes que o congelador em segundo plano da Samsung suspenda o processo.

Os 13 aplicativos de LINE a YouTube (Morphe) usam APIs padrão do framework Android e dispensam análise do código do aplicativo. Onde disponível, a limpeza de GPU possui uma chave separada.

Quando o bloqueio de tarefas está ativado, o módulo também cancela tarefas pendentes correspondentes (incluindo tarefas do WorkManager) quando o aplicativo é iniciado. Desativar a chave não restaura tarefas já canceladas. Se atualizações ou sincronizações estiverem atrasando, desative a opção afetada e reinicie o aplicativo.

**Para quem está atualizando da v0.9.18 ou anterior** — Removemos KWGT e Raincord para evitar travamentos na inicialização causados por Pairip / LSPatch. Se qualquer um desses aplicativos ainda estiver selecionado no Vector, desmarque-o no escopo do App Battery Tools.

O LANDrop libera recursos somente após confirmar o encerramento do mecanismo pertencente àquela tela, nunca durante transferências ou descobertas em segundo plano. A correção do Continuity Service permite que a solicitação original de parada seja concluída até o fim.

Não há garantia de uma porcentagem fixa de economia de bateria ou memória. Consulte o [registro de implementação e validação 0.5.0 (japonês)](testing-0.5.0.md) para notas históricas de testes.

## Detector de processos zumbis e encerramento de tarefas

A aba **Zumbis** faz varreduras sob demanda em busca de serviços auxiliares Shizuku/root duplicados e obsoletos, serviços auxiliares órfãos cujo aplicativo pai já foi encerrado e processos defunct (zumbis) do sistema operacional, permitindo encerrá-los individualmente ou todos de uma vez.

- Executa apenas quando você abre ou atualiza a aba, sem monitoramento em segundo plano.
- Daemons essenciais do sistema, como `system_server`, Shizuku, Sui e Vector, são sempre protegidos contra encerramento acidental.
- Requer acesso root (`su`) concedido via KernelSU ou gerenciador root compatível.

## Configurações do Digi Police

O módulo impede que o serviço de posicionamento seja executado quando **Receber notificações de área (エリア通知を受信する)** estiver desativado. Quando o serviço de notificações de área é encerrado, os receptores de localização registrados por ele também são liberados. Com a opção ativada, intervalos de solicitação, precisão, mapas e bloqueio de chamadas mantêm seu comportamento original.

## Configuração

1. Instale a versão estável. Ative o módulo no Vector e habilite os escopos dos aplicativos em que deseja usá-lo.
2. Abra a aba **Status** no App Battery Tools e confirme que a análise foi concluída.
3. Reinicie os aplicativos alvo. Não é necessário reiniciar o sistema operacional.

A aba **Apps** contém uma chave geral e chaves específicas por aplicativo. É possível alternar de forma independente cada uma das sete opções do Vincular ao Windows, além da verificação ANR e limpeza de memória do Simeji e das opções do Dynamic Island. Reinicie o app afetado para aplicar as alterações. Com o módulo carregado no SystemUI, os ajustes do MicroG da Pasta Segura e do DevCheck entram em vigor imediatamente.

### Proteção contra travamentos (CrashGuard)

Se um aplicativo alvo travar repetidamente logo após ser aberto, o CrashGuard (`AppCrashGuard`) bloqueia automaticamente o registro de hooks no processo afetado. A aba **Status** lista os aplicativos cujos hooks estão bloqueados.

Depois de resolver a causa, toque em **Redefinir CrashGuard & cache de análise** na aba **Status** para limpar o estado de proteção e o cache de descoberta de hooks do módulo para todos os aplicativos alvo e iniciar a descoberta novamente. Cada aplicativo alvo mantém seu próprio cache de chamadores. Aguarde a conclusão da análise e reinicie os aplicativos que estavam bloqueados.

Quando a versão do módulo, a versão do aplicativo alvo ou a compilação do sistema operacional muda, o CrashGuard redefine automaticamente o estado de proteção afetado na próxima inicialização.

### Aparência, idiomas e licenças

A tela de configurações usa Material 3. Em dispositivos compatíveis, ative **Material You** na aba **Sobre** para combinar com o papel de parede usando Dynamic Color, ou desative para usar o tema azul padrão. As alterações entram em vigor imediatamente. Outros dispositivos usam o tema azul padrão.

A interface do aplicativo oferece suporte a **10 idiomas** — português (Brasil), inglês, japonês, coreano, chinês simplificado, chinês tradicional, russo, indonésio, turco e espanhol — e é compatível com a configuração de idioma por aplicativo do Android 13+ (`locales_config.xml`).

Abra **Licenças de código aberto** na aba **Sobre** para visualizar o próprio aplicativo e suas bibliotecas de código aberto em uma única lista em tela cheia. Você pode pesquisar por nome, licença, ID ou versão e abrir qualquer item para copiar o texto da licença.

## Operação em segundo plano

O aplicativo do módulo não possui serviço residente, temporizador periódico, alarme ou tarefa agendada. Os hooks rodam dentro dos aplicativos alvo. As threads de descoberta inicial e de coleta de metadados Binder encerram-se um segundo após ficarem ociosas, e as varreduras de processos zumbis rodam apenas sob demanda. O Android pode manter o processo em cache, mas ele não realiza nenhum monitoramento periódico.

Os resultados da descoberta de hooks via DexKit para cada aplicativo alvo, incluindo resultados sem correspondências, são armazenados apenas nos dados privados do módulo. A descoberta é executada no primeiro uso e repetida após atualização do módulo, do aplicativo alvo ou do sistema operacional, alteração nas regras de descoberta ou redefinição manual. Se a descoberta for interrompida, o módulo faz até três tentativas no total.

Para aplicativos que exigem análise de chamadores, o módulo verifica quais métodos chamam os métodos interceptados para que otimizações do compilador não ignorem os hooks. Ele armazena os resultados no cache de código do aplicativo alvo e executa a varredura em uma thread separada apenas quando não puder reutilizar esses resultados. Os callbacks normais dos hooks nunca varrem arquivos DEX.

## Compatibilidade e limitações

Para reduzir o tamanho do APK, a compilação de lançamento usa redução de código e recursos com R8, suporta apenas a ABI `arm64-v8a` e inclui apenas os 10 idiomas suportados (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`).

Os caminhos do Digi Police foram verificados na versão 3.7.0. O DexKit valida os tipos, o significado e a unicidade das correspondências de serviço Java e registro/limpeza de localização. Como as configurações são implementadas em Dart, a verificação do estado desativado só é habilitada para versões AOT verificadas. Se o modelo de configurações mudar, a supressão de inicialização é ignorada e a tela de status explica o motivo. Configurações antigas não são usadas para suprimir notificações necessárias.

O benefício depende de quanto tempo o posicionamento desnecessário ficaria ativo. Uma porcentagem uniforme de economia não é garantida.

O código-fonte está disponível em [OneUI-Mods/app-battery-tools](https://github.com/OneUI-Mods/app-battery-tools).

Informações para desenvolvedores: [Desenvolvimento (japonês)](development.md), [Lançamento (japonês)](releasing.md) e o [índice de investigações](investigation/README.en.md).

[Build environment / Ambiente de compilação](build-environment.md)

## Apoie o desenvolvimento

Se este projeto é útil para você, considere apoiar meu trabalho pelo [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoie o desenvolvimento](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
