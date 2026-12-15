# Instruções do sistema { #system-prompts }

Abrir **Configurações → Prompts do sistema** para gerenciar as configurações de prompt reutilizáveis.

## Crie e edite { #create-and-edit }

Novos prompts começam em **Em branco** ou **Padrão**. O editor possui três modelos ordenados:

- **Sistema** Define a mensagem completa do sistema visível do provedor.
- **Usuário** Define as mensagens comuns do usuário.
- **Assistente** Define as mensagens comuns do assistente.

Use **Adicionar variável** para inserir uma etiqueta arredondada no cursor. **Texto simples** Mostra o mesmo modelo com chaves duplas. **Mensagem do usuário** e **Resposta do assistente** marcam para onde vai o texto original. Cada um desses dois templates precisa exatamente de um `{{prompt}}` para salvar.

Copiar ou cortar uma etiqueta coloca sua fonte, como `{{date}}`, na área de transferência. Quando você cola, o rico editor transforma variáveis reconhecidas em rótulos. O texto simples mantém as chaves visíveis. Para mostrar um nome de variável literal, cole `\{{date}}`.

`{{memory_catalog}}` Lista os nomes e as descrições das memórias quando o acesso à memória salva e as ferramentas de memória estão habilitadas.

As variáveis de contexto incluem `{{time}}`, `{{date}}`, `{{sent_time}}`, `{{sent_date}}`, `{{active_memory}}`, `{{skill_catalog}}`, `{{current_model_id}}` e `{{message_model_id}}`. `{{current_model_id}}` é o modelo selecionado para a solicitação de saída. `{{message_model_id}}` é resolvido separadamente para cada mensagem histórica comum do modelo que a criou e está vazia quando essa mensagem não possui identidade do modelo. O legado `{{model_id}}` permanece legível como um apelido de `{{current_model_id}}`, mas não é mais oferecido para novos modelos.

As variáveis de orientação de ferramentas salvas mais antigas não são mais oferecidas. Se um modelo personalizado ainda contiver um, ele aparecerá como um item desconhecido removível e não contribuirá com texto para visualizações ou solicitações. Abrir o editor não reescreve o modelo salvo.

As variáveis são resolvidas imediatamente antes de cada solicitação do provedor de saída, incluindo a solicitação inicial, as continuações da ferramenta e as tentativas de transporte. `{{active_memory}}` e `{{skill_catalog}}` são capturados uma vez quando uma resposta começa e permanece fixa para cada solicitação dessa resposta para preservar a estabilidade do cache. As edições de resposta média se aplicam à próxima resposta; A memória ativa atual pode ser lida com `active_memory_read`. As visualizações do editor usam valores de exemplo sem congelar os valores de solicitação futuras.

O modelo de sistema estruturado selecionado possui totalmente o prompt do sistema comum. O Agora não anexa memória, habilidade, tempo de execução ou texto de orientação de ferramenta ocultos. O modelo padrão começa com um item de texto editável que contém resposta, ferramentas, memória, habilidades, conversas anteriores, web, dispositivos, subagentes e automação e perguntar ao usuário. Essas seções permanecem presentes, independentemente das ferramentas habilitadas. O catálogo de memórias e o catálogo de habilidades seguem, com a memória ativa por último. Acessar configurações de controle da disponibilidade da ferramenta; Remover uma variável remove seu conteúdo do prompt.

Os modelos de usuário e assistente se aplicam apenas a mensagens de conversação comuns. Mensagens de ferramentas, compactação de contexto, geração de títulos e outros caminhos de geração especial mantêm seus formatos dedicados. Salvar é explícito. Deixar um editor alterado pergunta se deve descartar seu rascunho.

## Gerenciar e selecionar { #manage-and-select }

Os prompts podem ser editados, duplicados, excluídos e marcados como o padrão global. Uma conversa pode herdar esse padrão ou selecionar outro prompt salvo.

Apenas cópias exatas e não modificadas de padrões antigos conhecidos de padrões internos são atualizados automaticamente. O texto personalizado do sistema e os wrappers de mensagens são preservados. O padrão integrado é definido pelo aplicativo e pode mudar com o comportamento do produto.
