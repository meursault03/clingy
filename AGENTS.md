# clingy • guia local
- Preservar instruções e trabalho já existentes. Discutir mudanças de stack, escopo, custo e privacidade com João. Preço operacional R$ 0, duas identidades, Android.
- Localizar o RF em docs/PRODUCT.md e o aceite em docs/DELIVERY.md. Para sync, dados e permissões ler docs/ARCHITECTURE.md. Para UI, arte ou widget ler DESIGN.md e abrir a referência pertinente.
- Usar nomes de domínio em inglês. Manter regra, operação e teste próximos. Domínio Kotlin sem Android, Firebase ou Compose. Nenhuma View consulta Firestore. Sem wrappers CRUD ou módulos vazios. Testar a regra de dependência com uma violação controlada.
- Textos em resources, locale padrão inglês. Sem nomes, UIDs, datas pessoais ou tokens fixos no código. Fixtures só em debug/test. Não registrar títulos, tokens ou payloads pessoais.
- Depois de criar o wrapper, verificar ./gradlew testDebugUnitTest lintDebug assembleDebug e, com dispositivo, ./gradlew connectedDebugAndroidTest. Atualizar estes comandos se a estrutura mudar. Rodar testes de Rules em emulador isolado. Não usar produção no CI.
- Cada mudança deve ter evidência do aceite, inclusive erro e retomada pertinentes. Atualizar somente a fonte afetada. Distinguir testes rodados, simulados e pendentes. Uma imagem de referência nunca substitui uma tela implementada.
