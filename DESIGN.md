# clingy • Design
## A cena que orienta o produto
Duas pessoas dividem o sofá enquanto fazem coisas diferentes. A graça vem do olhar de canto e da proximidade. Ao abrir o app, o usuário deve descobrir o próximo compromisso antes de precisar rolar. Ao voltar sem tarefas, ainda encontra os pets em casa.

A referência aprovada é references/original.png. Preserve o peso arredondado do título, os riscos irregulares, o sofá vermelho, a agenda em linhas e o cachecol compartilhado. As variações são estudos. Não reproduzir erros de lettering, datas ou textos da arte gerada. Usar “clingy” com um ponto no i. Não usar screenshots como UI.

## Tokens iniciais
| Papel | Light | Dark |
|---|---|---|
| Canvas | #FFF4E4 | #20243D |
| Texto | #211D20 | #FFF4E4 |
| Texto secundário | #574D49 | #DADBED |
| Separador | #756961 | #989BB4 |
| Together | #FFE083 | #FFE083 |
| Tinta sobre amarelo | #211D20 | #211D20 |
| Acento ilustrado | #F35439 | #FF8068 |
| Ação preenchida | #A83221 | #FFE083 |
| Texto sobre ação | #FFF4E4 | #211D20 |

Azul #536CC8 para roupas e detalhes. Lavanda #A4A9E4 é fundo de apresentação opcional. Textura restrita às ilustrações. Nada de granulado sob letras pequenas. Material 3 fornece semântica e comportamento. Substituir cores dinâmicas, formas e tipografia padrão. Evitar uma pilha de cartões. Reservar contêineres arredondados para widgets, seleções e sheets.

Proposta de tipos locais Bricolage Grotesque ExtraBold para títulos e DM Sans para leitura. Incluir licenças ao distribuir fontes. Fallback sans do sistema. Display 36/40 sp, heading 24/30, atividade 18/24 semibold, corpo e hora 16/22, apoio 14/20. Horas tabulares. Grade de 4 dp, margem 20 dp, intervalo 12 dp, alvo mínimo 48 dp. Validar contraste e escala 200%. Permitir linhas adicionais antes de truncar. Não depender da cor para indicar participante ou seleção.

## Superfícies
**Today** • Cabeçalho com data, sofá em faixa de até 22% da altura útil e lista com horas alinhadas à esquerda, título e participante no meio e conclusão à direita. Together recebe marca amarela e texto. Com pouca altura ou fonte ampliada, recolher a arte. Toque na linha edita. Checkbox conclui com Undo. Anytime separado. Vazio “Nothing planned yet” e Add activity. Navegação Today / Calendar / Us com sublinhado no item ativo. Botão + fora da última linha e dos gestos do sistema.

**New activity** • Abrir com foco em Title e participante atual sugerido. Chips com os dois nomes e Together. Save habilitado com título válido e participante. Date, Time, End, Repeat e Reminder opcionais e progressivos. Ao abrir por uma data, sugerir esse dia e permitir limpar. Erro junto ao campo. Ao editar série perguntar “Just this one”, “This and following” ou “Entire series”. Preservar rascunho em conflito.

**Calendar** • Mês navegável, Today para retornar, seleção por toque com lista do dia abaixo. Usar calendário real, início da semana conforme dispositivo. Pontos resumem presença e TalkBack lê data e quantidade. Em largura estreita usar dias com alvo ampliado verticalmente e alternativa de lista. Evitar esconder compromissos simultâneos.

**Us** • Contador com data editável e dupla. Ações Hug, Poke, Surprise e Goodnight. Cheer fica na tarefa concluída. Wardrobe abre prévia, escolha de personagem, espécie e peças. Cancel restaura estado, Save outfit confirma. Dois pets idênticos permanecem distinguíveis por posição e nome. Configuração de notificações pertence a cada pessoa.

**Estados comuns** • “Waiting to sync” para escrita pendente, “Couldn’t save. Try again” com rascunho preservado em erro. Sem acesso ocultar conteúdo. Ao iniciar offline sem cache, “Connect to load your agenda”. Sem mensagens de culpa ou rankings.

## Pets e movimento
Usar references/poses.png como referência aprovada de formas, cores, expressões e textura dos animais. A prévia de movimento em assets/duo/index.html usa essa prancha diretamente. Olhos semicerrados e silhuetas simples. Orelhas, patas e cauda precisam permanecer legíveis em escala pequena. Gato preto recebe recorte claro sobre o fundo escuro. Cachorro mantém pelo marfim opaco. Cachecol, suéter listrado e boina são exemplos de peças. Não fixar espécie por pessoa ou roupa por gênero.

Para MVP comece com duas bases sentadas e uma peça intercambiável por espécie. Defina âncoras normalizadas por espécie e pose para pescoço, cabeça e torso. Ordem sugerida de desenho: cauda, corpo, roupa, cabeça, acessório e patas à frente do objeto. Marcar incompatibilidades por pose, preservar escolha ao retornar. Reusar poses com composição independente dos lados. Testar gato/gato, cachorro/cachorro e os dois pares mistos. Nunca exibir outro animal ao faltar uma pose.

No app, respiração discreta, piscada irregular, pausa para trabalhar, ler ou dormir e reações curtas. O gesto explícito interrompe idle e retorna ao estado anterior. Goodnight dura até a manhã ou nova interação. Proposta de 180 ms para controles e 0,8–1,5 s para reação. Parar ao sair da tela. Com movimento reduzido usar pose estática e confirmação textual. Uma tarefa agendada sugere uma cena sem afirmar presença real.

## Widgets
Us compacto mostra número e “days together”, expandido inclui dupla. Today compacto mostra próximo item, expandido mostra linhas com conclusão. Pets mostra pose atual e uma ação explícita sem gesto oculto. Adaptar por espaço disponível, testar redimensionamento e dois widgets com configurações diferentes. Prever Refresh, instante da última atualização quando defasado e estado desconectado. Renderizar poses estáticas sem loop contínuo. Nunca embutir texto funcional na imagem. Usar conteúdo acessível e ocultar arte puramente decorativa do TalkBack.

## Revisão das pranchas
- references/main.png mostra o conjunto Today, Calendar e Us. A grade gerada começa na terça por conveniência visual. Calcular as colunas conforme a localidade real. Separar o contador da ilustração em larguras pequenas.
- references/editor-wardrobe-night.png mostra New activity, Wardrobe e Today noturno. Ignorar a quarta aba e a duplicação de Today no estudo noturno. Manter as três abas de main.png. Fazer a prévia vestir a peça selecionada, sem misturar categorias no filtro ativo. Ocultar o cabeçalho ilustrado ao abrir o teclado.
- references/poses.png é um estudo de expressão, sem divisão em frames ou garantia de registro entre poses. As cores dos controles seguem os tokens com contraste, mesmo quando o mockup usa vermelho mais claro.
- assets/sofa.png e assets/hug.png são cenas estáticas para o protótipo da dupla original. O abraço tem halo colorido. Conferir em fundo escuro. Não são peças de vestuário separadas nem sprites animados.

## Revisão 2 • Wardrobe
As seis exportações em references/figma/ prevalecem sobre os estudos anteriores para layout. [Arquivo editável](https://www.figma.com/design/OL1XwB4GAg771nd0PUEbuB) e [Wardrobe](https://www.figma.com/design/OL1XwB4GAg771nd0PUEbuB?node-id=1-194).
O gato não tem boca nem marca central no focinho. Expressão pelos olhos, orelhas e postura. Preservar o traço granulado de poses.png. Em Eyes oferecer Side-eye (padrão), Round, Sleepy e Bright, independentes de espécie e roupa. Mostrar seleção na prévia, aplicar com Save look e descartar ao cancelar. A piscada restaura o estilo escolhido. A imagem do Figma é uma prévia estática. Preparar base sem olhos e camadas alinhadas por espécie antes de animar.

### Continuidade do gato
O gato tem quatro bigodes, dois de cada lado, sem boca ou marca central. Essa regra prevalece sobre as pranchas anteriores. No sofá de Today, a camada vetorial `sofa_whiskers` acompanha a imagem inteira, inclusive as margens transparentes. Não duplicar os fios ao substituir a base.

No Wardrobe e nas poses de repouso, trabalho, sono e abraço, os estudos mostram só o par da esquerda. Completar o outro par ao preparar cada base. No abraço, respeitar a oclusão pelo cachorro. Os bigodes acompanham a cabeça, independentemente dos olhos, roupa ou lado da tela. Conferir início, meio e fim de cada gesto, piscada e retorno ao repouso, nos dois temas e em tamanho de widget. A pose estática com movimento reduzido segue a mesma regra.
