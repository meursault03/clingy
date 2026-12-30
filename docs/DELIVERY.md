# Entrega incremental
## M0 • Primeiro build
Verificar SDK/JDK e projeto existente antes de gerar Gradle. Pin de versões compatíveis e wrapper. Debug com fake local sem credenciais e release sem fallback fake. Tema, preview Today e teste de regra pura com Clock fixo. CI de build, lint e testes em dados fictícios. Impedir imports proibidos e ciclos entre features. Validar a checagem com fixture inválida.

## M1 • Uma atividade nos dois celulares
Implementar primeiro RF02–03 com Today. Criar Movie night às 19:30 para Together, editar, concluir e reabrir. Depois ligar RF01 e emulador. A altera horário e B conclui a partir da revisão anterior. Testar conflito sem perda silenciosa. Simular offline, morte de processo, reconexão e exclusão concorrente. Negar usuário anônimo, terceiro autenticado, participante inventado e tentativa de alteração de permissões.

## M2 • Teste de risco antes de ampliar a UI
RF07 e RF10 com Today e Us. S23 → A36 e A36 → S23. Medir do commit confirmado ao conteúdo visível no launcher. Registrar versão Android/One UI, rede, estado da tela, bateria, restrições, horário de envio, chegada e renderização. Repetir com app aberto, em segundo plano, removido dos recentes e em Doze. Testar sem rede e parada forçada separadamente. Uma amostra acima de 300 s com conexão é falha a investigar. Mostrar máximo e quantidade de falhas, inclusive mensagens ausentes. Se persistir, discutir requisito com João. Não concluir que há garantia de entrega. Repetir com sinal duplicado e falha após commit.

## M3 • Agenda
RF04–06. Testar segunda e quarta até o último dia do semestre, 31 de janeiro, 29 de fevereiro, travessia da meia-noite, exceção movida e conclusão individual de série. Cancelar lembrete antigo ao mover. Desligar alertas em um aparelho e confirmar independência no outro. Verificar atualização do contador na virada do dia e sem data.

Status 0.3.0: regras de domínio, expansão limitada, exceções, divisão atômica de série, preferências RF06, agendamento inexato (`setAndAllowWhileIdle`), tipografia local, `Us` Option A e `DuoScene` revisado implementados e verificados localmente (unitários, emulador Firestore 9/9, worker 4/4, `lintDebug`, `assembleDebug`, `assembleRelease` e testes instrumentados/capturas em AVD `Pixel_10_Pro`). **Pendente validação física em S23 ↔ A36**: matriz de latência M2 (0/12 linhas executadas), entrega FCM real com Worker relay implantado e comportamento real de Doze/notificações em ambos os aparelhos.

## M4 • Dupla e acabamento
RF08–09 e widget Pets. Demonstrar dois animais iguais, salvar roupa, reiniciar, abraçar, cutucar, enviar surpresa, reagir à conclusão e dormir. Garantir ausência de replay após reconectar. Testar fonte 200%, TalkBack, movimento reduzido, telas pequenas, temas e widget estreito. Validar screenshots contra DESIGN.md.

## Entrega privada
Proteger chave de assinatura fora do Git, testar atualização de APK preservando dados nos dois aparelhos. Sem Play Store, analytics ou serviços pagos por padrão. Registrar resultados, pendências e versão para voltar atrás. Nenhuma etapa foi executada neste kit.
