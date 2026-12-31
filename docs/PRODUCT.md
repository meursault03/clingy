# Produto e critérios de aceite
Uma agenda para duas pessoas que querem enxergar o dia de ambas e planejar tempo juntas. O MVP deve funcionar com uma única atividade, sem importar grade, personalizar pet ou preencher perfil completo.

| RF | Ação | Aceite observável |
|---|---|---|
| 01 | Entrar com Google | Somente duas identidades provisionadas acessam o espaço. Terceira conta autenticada recebe acesso negado. Ao sair, remover dados visíveis inclusive widgets e lembretes. |
| 02 | Criar, alterar, concluir, reabrir ou excluir | Ambos podem consultar. Só o responsável pode alterar, concluir, reabrir ou excluir uma atividade individual. Autor e participantes são independentes. Uma atividade Together aparece uma vez e qualquer um pode concluí-la para ambos. Permitir desfazer exclusão antes de confirmar a remoção. |
| 03 | Organizar horários | Apenas título e participante são necessários. Aceitar sem data, só data, início ou intervalo. Fim exige início e deve ser posterior. Evento atravessando meia-noite tem data final explícita. Sobreposição é permitida. |
| 04 | Consultar Today e Calendar | Compartilhado por padrão. Filtros por pessoa incluem Together. Itens sem data continuam acessíveis em Anytime. Mês abre o dia escolhido. Sem dados locais disponíveis, distinguir carregamento de dia vazio. |
| 05 | Repetir | Diária, semanal com vários dias, mensal e anual. Intervalo positivo e término opcional inclusivo. Exigir data inicial. Editar uma ocorrência, esta e futuras ou a série. Concluir uma mantém as demais abertas. |
| 06 | Configurar avisos | Cada pessoa escolhe criação, conclusão, alteração conjunta, lembrete, resumo e carinho independentemente. Permissão recusada mantém agenda utilizável. Reagendar ou excluir cancela alerta antigo. |
| 07 | Ver widgets | Today mostra agenda e conclusão. Us mostra dias de namoro. Pets mostra a dupla e ação de carinho. Atualizações locais imediatas, remotas com objetivo de até 5 min. Tocar abre o contexto certo. |
| 08 | Personalizar | Escolha independente entre gato e cachorro, inclusive dois iguais. Animais unissex. Peças de estilos distintos sem bloqueio por gênero. Salvar aparência persiste no outro aparelho e em widgets. |
| 09 | Interagir | Hug, Poke, Surprise, Cheer e Goodnight. Abraço, cutucada, objeto na sala, reação a uma ocorrência e sono conjunto. Repetir uma tentativa de rede não repete o gesto. Respeitar redução de movimento. |
| 10 | Contar dias | Data inicial editável, opcional. Sem data mostrar Set our date. Proposta de contagem por dias civis decorridos, início = 0, no fuso do casal. Não aceitar início futuro. |

## Cortes e propostas
Primeiro uso com agenda e dois widgets é um marco testável. O MVP completo inclui RF01–10. Se o prazo apertar, discutir cortes antes de retirar funções. Proposta inicial de lembretes opt-in e lembrete pessoal por atividade. Inglês com recursos traduzíveis. Português, coelho, capivara, decoração, iluminação dinâmica e comportamentos avançados ficam para depois. Importação .ics, Google Calendar, sugestões de tempo livre, Kiss e Cuddle aguardam priorização. Sem chat, galeria, cobrança, streaks ou punições.
RF08 • Trocar olhos sem alterar roupa ou espécie. Validar persistência após reinício, sincronização e renderização nos widgets. Para registros sem eyeStyle usar side_eye.
