# clingy
*CLINGY Loves It, Never Guilt-trips You.*

Agenda Android privada para João e Bia. Projeto Kotlin e Jetpack Compose em um módulo `app`. Interface em inglês, documentação em português.

## Início local
Abra a raiz no Android Studio com JDK 21 e SDK 36. O alvo mínimo é Android 8 (API 26). A variante debug usa dados fictícios em memória e o fuso do aparelho. Recriar a Activity preserva a sessão. Encerrar o processo descarta as mudanças. A variante release informa que a agenda ainda não foi configurada.

- `./gradlew testDebugUnitTest lintDebug assembleDebug` verifica domínio, estado, dependências e build. A primeira execução baixa dependências do Google e Maven Central.
- `./gradlew connectedDebugAndroidTest` executa o fluxo de interface em dispositivo ou emulador.
- Para conferir RF02–03, use **+**, crie **Movie night** para **Together** às **19:30** e salve. Toque na linha para editar. Use o círculo para concluir e reabrir. Tente salvar com fim anterior ao início e corrija a data final. Limpar a data leva a **Anytime**.

Calendar usa o seletor de data do sistema. Us, recorrência, lembretes e sincronização ficam para as etapas seguintes. Não use a demonstração como registro de compromissos reais.

| Pergunta | Fonte |
|---|---|
| O que entregar e como validar? | docs/PRODUCT.md |
| Onde vivem as regras e como sincronizar? | docs/ARCHITECTURE.md |
| Como desenhar cada superfície? | DESIGN.md e references/ |
| O que testar e em qual ordem? | docs/DELIVERY.md |
| Como orientar o agente local? | AGENTS.md |

A prancha original define o traço. A especificação define o comportamento e prevalece sobre datas, texto e controles ilustrativos nas imagens. Os 842 dias são fictícios. Não inferir a data real. Não distribuir configurações privadas junto com o código.
Telas atuais em references/figma/ e [Figma editável](https://www.figma.com/design/OL1XwB4GAg771nd0PUEbuB). Comece por START.md.
