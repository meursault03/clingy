# Arquitetura proposta • decisões revisáveis
## ADR 01 • Uma aplicação modular
Dois aparelhos, um espaço. Um módulo Gradle app, pacotes por responsabilidade. Evitar criar infraestrutura para terceiros. Composição na raiz instancia adaptadores. Cada feature expõe operações e modelos, sem acesso aos detalhes de outra. Sem DI framework até haver necessidade.

- schedule controla atividades, intervalos, séries e projeção do dia. Entrada de tempo explícita e java.time no domínio.
- relationship controla a dupla e a data de início. companions recebe resumos da agenda e relógio para determinar poses. Não escreve em schedule.
- UI Compose observa StateFlow dos ViewModels. Widgets Glance usam as mesmas projeções e operações de conclusão. Não dependem de ViewModel vivo. Salvar snapshot mínimo por sessão com timestamp, sem fila paralela de alterações.
- data implementa as interfaces usadas pelas operações em Kotlin. Limitar SDK, listeners e DTOs ao adaptador Firebase. DataStore para preferências de dispositivo. Não duplicar a agenda em Room antes de provar uma lacuna do cache.
- notifications agenda e cancela lembretes locais por ocorrência. Reconciliar após reinício, alteração de hora, sincronização e troca de conta. Respeitar permissão do Android.

## ADR 02 • Firebase Spark, sem conta de faturamento
Login Google e Firestore com um espaço fixo, sem pareamento público. Começar com Rules negando tudo, obter os dois UIDs por login e provisioná-los fora do repositório. Autorizar explicitamente caminhos por UID e ação. Autenticação sozinha não concede acesso. Validar tipos, campos desconhecidos, enums, limites e autoria imutável. Negar escrita de membros e configurações de autorização. Testar acesso direto, listas e subcoleções. No logout tratar alterações pendentes antes de encerrar sessão, parar listeners e apagar snapshots, cache de sessão e alarmes. Não exibir cache antes de validar a identidade.

### Contratos propostos
| Caminho lógico | Conteúdo e restrição |
|---|---|
| shared/home | sinceDate opcional YYYY-MM-DD, zoneId IANA sugerido America/Fortaleza, names map opcional (por UID permitido), updatedAt. Ambos editam. |
| activities/{id} | ID gerado uma vez no cliente, title 1–160 após trim, createdBy, participants 1–2 UIDs distintos permitidos, date?, start?, endDate?, end?, zoneId, repeat? (opcional desde 0.3.0: `{frequency, interval, weekdays?, until?}`), completed, revision, updatedAt, deletedAt?. Docs 0.2.0 sem `repeat` permanecem válidos e lidos como não recorrentes. |
| activities/{id}/exceptions/{originalDate} | Identidade pela data original (`YYYY-MM-DD`), mesmo após mover. Campos: `activityId`, `originalDate`, `skipped`, `completed`, `override?` (`title`, `participants`, `date`, `start`, `endDate`, `end`), `revision`, `updatedAt`. Leitura via `collectionGroup("exceptions")`. |
| pets/{uid} | species cat/dog, eyeStyle (side_eye, round, sleepy, bright), outfit por slot com IDs de catálogo estáveis. Proposta de edição pelo próprio usuário (M4). |
| gestures/{id} | from, to, kind, occurrenceRef?, createdAt. Destino é o parceiro. Reusar ID nos retries e ignorar eventos já vistos (M4). |
| preferences/{uid} | Preferências pessoais com leitura e escrita apenas pelo dono (merge). Campos FCM (`fcmToken`, `fcmUpdatedAt`) + toggles RF06 (`notifyCreate`, `notifyComplete`, `notifyTogetherEdit`, `remindersEnabled`, `dailySummaryEnabled`, `dailySummaryTime`, `notifyAffection`, `defaultReminderMinutes`, `hideLockScreenDetails`, `activityReminders`, `prefsUpdatedAt`). |

### Limitações de lembretes locais (0.3.0)
- Agendamento usa `AlarmManager.setAndAllowWhileIdle(RTC_WAKEUP, ...)` — sem permissões `SCHEDULE_EXACT_ALARM` ou `USE_EXACT_ALARM`.
- Em Android Doze / economia de bateria, lembretes podem sofrer desvio aproximado de ~1–15 min.
- Sem permissão `POST_NOTIFICATIONS` (Android 13+), lembretes são ignorados silenciosamente e a agenda permanece 100% utilizável.
- `SyncBootReceiver` reconcilia alarmes após `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_CHANGED` e `TIMEZONE_CHANGED` usando o snapshot local em DataStore.
- Antes de gravar dados reais 0.3.0 em produção, publicar as regras atualizadas: `firebase deploy --only firestore:rules`.

Datas civis separadas dos instantes de auditoria. repeat contém frequency, interval, weekdays e until inclusivo. Expandir apenas janela visível, incluir eventos que começaram antes dela e exceções movidas para dentro. Proposta para 31 e 29/02 inexistentes: pular. Para dividir série, limitar antiga à véspera e criar sucessora atomicamente. Validar as exceções futuras antes da divisão. Se houver conflito de mapeamento, preservar tudo e pedir resolução. Não materializar todos os dias.

Usar patches específicos e comandos de estado explícito como complete(true), evitando inversão em retry. Atualização condicional por revision crescente nas Rules, rejeitar gravação baseada em versão antiga. Preservar rascunho até confirmação, recarregar estado e oferecer reaplicar. Em cache offline, sinalizar pendência. Testar negação tardia e reinício do processo. Cache parcial não equivale a backup. Planejar exportação privada antes de depender da agenda como registro único.

## ADR 03 • Atualização remota
Listeners em primeiro plano. Após confirmação no servidor, cliente solicita a um Worker Free um aviso FCM sem conteúdo privado. Worker autentica token, confere UID, deriva destinatário, limita frequência e deduplica ID. Credenciais de envio apenas no servidor. Registrar tentativa durável antes da escrita e reconciliar após reinício para minimizar a janela entre commit e aviso. Worker opcional para desenvolvimento local. Validar custo e entrega antes de considerar aprovado em produção.

Ao receber sinal, buscar estado autorizado, renovar snapshot, widgets e lembretes. Duplicatas ou sinais fora de ordem apenas provocam reconciliação. WorkManager periódico como recuperação, nunca como relógio de cinco minutos. Sem prioridade alta para refresh silencioso. Sem rede ou com processo interrompido pode haver atraso. Mostrar última atualização e ação Refresh. Uma falha de push não desfaz atividade salva.

Referências técnicas
- https://firebase.google.com/docs/firestore/manage-data/enable-offline
- https://firebase.google.com/docs/firestore/quotas
- https://firebase.google.com/docs/cloud-messaging/server-environment
- https://developer.android.com/develop/ui/compose/glance/glance-app-widget

### Permissões da agenda e atualizações

RF02 mantém a leitura compartilhada. As escritas usam os participantes já gravados,
inclusive quando alguém tenta mudar o responsável. Uma ocorrência exige permissão
na série e na atribuição individual existente. A autorização final é do Firestore.
Publicar as regras separadamente para que clientes antigos também respeitem RF02.

O canal opcional de atualização usa o Worker autenticado e a instalação confirmada
pelo Android. A configuração e os requisitos de assinatura estão em `worker/README.md`.
