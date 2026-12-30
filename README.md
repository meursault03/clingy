# clingy
*CLINGY Loves It, Never Guilt-trips You.*

Agenda Android privada para duas pessoas (RF01–RF07 e RF10 implementados até `0.3.0` / `versionCode 30000`). Projeto Kotlin e Jetpack Compose em um módulo `app`. Interface em inglês, documentação em português.

## Estado atual (0.3.0)
- **Today & Calendar (RF04)**: projeção unificada com filtro (`All` / pessoa, preservando `Together`), itens abertos antes de concluídos, eventos atravessando meia-noite, **Anytime** separado e estados distintos de carregamento, vazio, offline sem cache e erro.
- **Recorrência (RF05)**: diária, semanal com múltiplos dias, mensal e anual, intervalo positivo e data final inclusiva opcional; regras de salto para 31/01 e 29/02; edição/conclusão/movimentação/omissão de ocorrência individual e divisão atômica ("this and following").
- **Lembretes e notificações (RF06)**: preferências independentes por participante em `preferences/{uid}`, lembrete pessoal por atividade, recusa graciosa de permissão (`POST_NOTIFICATIONS`), privacidade na tela de bloqueio e agendamento inexato (`AlarmManager.setAndAllowWhileIdle`, sem permissão de alarme exato).
- **Us, Settings & Widgets (RF07, RF10)**: contador de dias no fuso do casal, nomes sincronizados, widgets Glance **Today** e **Us**, fontes locais **Bricolage Grotesque** e **DM Sans** (SIL OFL 1.1) e `DuoScene` com piscada irregular orientada a eventos e textura fiel da pelagem.
- **Pendente em hardware físico**: medições S23 ↔ A36 em `docs/M2_MEASUREMENT_PROTOCOL.md` (0/12 linhas), Worker relay publicado e entrega real de FCM/Doze. Wardrobe completo e gestos sincronizados ficam para M4 (RF08–09).

## Comandos locais
Abra a raiz no Android Studio com JDK 21 e SDK 36 (`minSdk = 26`).

- `./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease` verifica domínio, fronteiras arquiteturais, lint e APKs.
- `./gradlew connectedDebugAndroidTest` executa testes de interface em dispositivo ou emulador.
- `firebase emulators:exec --only firestore "/usr/bin/node --test firebase-tests/firestore.rules.test.mjs"` testa as regras do Firestore em emulador isolado (9/9).
- `node --test worker/test/worker.test.mjs` testa o relay Cloudflare Worker (4/4).
- Ao atualizar para 0.3.0 em projeto Firebase existente, publique as regras: `firebase deploy --only firestore:rules`.

| Pergunta | Fonte |
|---|---|
| O que entregar e como validar? | docs/PRODUCT.md |
| Onde vivem as regras e como sincronizar? | docs/ARCHITECTURE.md |
| Como desenhar cada superfície? | DESIGN.md e references/ |
| O que testar e em qual ordem? | docs/DELIVERY.md |
| Como medir latência física M2? | docs/M2_MEASUREMENT_PROTOCOL.md |
| Licenças de fontes locais | THIRD_PARTY_LICENSES.md |
| Como orientar o agente local? | AGENTS.md |

A prancha original e `references/figma/` (Revisão 2 de `DESIGN.md`) orientam o traço e a continuidade dos personagens. Os 842 dias e nomes `Sam`/`Alex` em testes/capturas são fictícios.
