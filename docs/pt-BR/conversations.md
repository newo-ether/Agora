# Conversas { #conversations }

Agora armazena conversas como árvores de mensagens. Editar uma mensagem anterior ou regenerar uma resposta cria outra ramificação sem excluir a outra ramificação.

## Crie e navegue { #create-and-navigate }

Use a gaveta de conversas para criar, renomear, pesquisar, fixar, arquivar ou excluir conversas. Dentro de um bate-papo, os controles de ramificação permitem que você se mova entre as respostas dos irmãos onde existem alternativas.

Role para revelar os botões à direita. As setas do meio saltam entre suas próprias mensagens. Abra **Mais → Navegação entre mensagens** para pular para qualquer mensagem, incluindo uma resposta. O destino acende brevemente.

Para uma mensagem extraordinariamente longa, **Ler mensagem completa** abre o mesmo painel que pressionar longamente a bolha e escolher **Selecionar texto**. Use Copiar lá para copiar toda a mensagem.

## Enviar e gerar { #send-and-generate }

A barra inferior seleciona o modelo e mostra a ocupação do contexto estimado. Durante uma geração normal—incluindo Compact—o controle de envio segue o mesmo estado de geração: torna-se **Parar** quando nenhum rascunho ou anexo está em espera e permanece **Enviar** quando o conteúdo pode ser colocado na fila. O conteúdo enfileirado é enviado automaticamente após o término da geração ativa.

Conversas longas usam o orçamento e o comportamento Compact configurado em **Configurações → Contexto**. Veja [Contexto](context.md).

## Títulos e prompts { #titles-and-prompts }

Os títulos das conversas podem ser gerados automaticamente usando [Geração de títulos](title-generation.md). Uma conversa pode herdar o padrão [Instruções do sistema](system-prompts.md) ou selecionar outra.

## Anexos { #attachments }

Você pode anexar imagens, vídeos, PDFs e arquivos compatíveis no campo de mensagem. Os recursos do provedor e os modelos de transcrição/geração habilitados determinam como cada anexo é processado.

## Chamadas de voz { #voice-calls }

Use o botão de chamada de voz para uma conversa de ida e volta. Durante a transcrição, você pode continuar falando. Se o reconhecimento ainda estiver pendente, o Agora une a continuação ao mesmo turno. Quando o assistente está lendo em voz alta, Agora verifica uma interrupção antes de enviar outra curva. Os fones de ouvido podem reduzir o eco do alto-falante.

## Sessões remotas { #remote }

Conecte-se a um computador em execução [Filo](https://github.com/newo-ether/filo) para abrir um Codex suportado ou uma sessão de Claude. **Online** Mostra que o Agora pode acessar o serviço. Se uma sessão permite acesso apenas ao histórico, você pode lê-la enquanto o cliente original mantém o controle.

- **Perguntar Ao Usuário** aparece acima do campo de mensagem. Escolha uma opção ou digite uma resposta. **Enviar** Envia a resposta e **Ignorar** deixa as perguntas sem resposta. O botão selecionado gira durante o envio. Uma resposta na história é somente leitura.
- **Tarefas** Mostra o plano estruturado do turno atual. **Meta** Mostra o objetivo da thread. Toque em qualquer cápsula para ver os detalhes. Ver o objetivo sozinho é normal quando o agente não forneceu nenhum plano. Uma lista de verificação em texto simples permanece na conversa.
- Se os uploads forem suportados, selecione uma foto ou arquivo ou cole uma imagem no campo de mensagem. Revise a visualização antes de enviar. O arquivo original vai para o computador.
- Para cartões de imagem gerados pelo Codex, use o Filo 0.5.1 ou posterior e mantenha a imagem salva no computador. Toque na imagem para ampliá-la. Os detalhes da ferramenta Claude PowerShell mostram o comando como código com sua saída abaixo.
