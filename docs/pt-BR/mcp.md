# MCP { #model-context-protocol-mcp }

O Agora pode se conectar a servidores MCP remotos e expor suas ferramentas a modelos de bate-papo compatíveis.

## Adicione um servidor { #add-a-server }

1. Abra **Configurações → MCP**.
2. Toque em **Adicionar servidor MCP**.
3. Escolha **Streamable HTTP** ou **SSE**.
4. Insira um nome de exibição e uma URL de http:// ou https://.
5. Adicione apenas os cabeçalhos HTTP personalizados exigidos pelo servidor e salve.

O HTTP transmissível é o transporte atual. O SSE está disponível para servidores MCP legados.

Valores de cabeçalho personalizados usam o mesmo armazenamento de configuração de segredo que as chaves de API: normalmente um envelope AES-GCM do Android Keystore, com fallback de texto simples de falha de criptografia. Eles podem conter tokens de autorização, portanto, proteja o dispositivo e as exportações e não adicione cabeçalhos que o servidor não exige.

## Conexão e descoberta de ferramentas { #connection-and-tool-discovery }

Um servidor habilitado se conecta em segundo plano. Seu status é mostrado como **Inativo**, **Conectando**, **Conectado** ou **Erro de conexão**. Use **Reconectar** no menu do servidor ou no editor para tentar novamente a descoberta.

Após uma conexão bem-sucedida, o Agora lista as ferramentas do servidor. Cada ferramenta descoberta é habilitada por padrão; Abra o Editor do Servidor para desativar as ferramentas individuais. Desativar o servidor torna todas as suas ferramentas indisponíveis sem excluir a configuração.

Os modelos recebem três entradas MCP fixas. `mcp_list_servers` Lista servidores habilitados com IDs estáveis, status de conexão local e contagens de ferramentas disponíveis, incluindo servidores e servidores indisponíveis sem ferramentas. Ele não se conecta ou atualiza e omite URLs de terminal, cabeçalhos e detalhes de erro. O `mcp_search_tools` descobre as ferramentas disponíveis e retorna seus esquemas de entrada completos; O `mcp_call_tool` invoca um `tool_id` descoberto exato com um objeto `arguments`. O servidor valida os argumentos específicos da ferramenta.

A pesquisa é global por padrão; A listagem primeiro é opcional. A pesquisa oferece suporte a palavras-chave, navegação de consulta vazia, filtragem e paginação exatas `server_id`. IDs de servidor desconhecidos ou desabilitados retornam `invalid_server`; Servidores habilitados que não estão conectados atualmente retornam `server_unavailable`. Um servidor conectado válido sem ferramentas correspondentes retorna uma página vazia. Uma pesquisa com escopo nunca volta silenciosamente para a pesquisa global. Somente ferramentas conectadas e habilitadas podem ser descobertas ou chamadas.

As leituras, pesquisas e chamadas de diretório usam o pipeline de ferramentas normal da Agora e seus resultados permanecem no histórico de conversas. Alterar servidores ou suas listas de ferramentas não reescreve as três definições de entrada ou resultados anteriores, preservando a elegibilidade do reutilização do cache do prompt. Adicionar a entrada da lista muda esse prefixo uma vez; Os hits reais ainda dependem do provedor, modelo, prompt do sistema, janela de contexto e tempo de vida do cache.

## Editar ou remover um servidor { #edit-or-remove-a-server }

Toque em um servidor para editar seu transporte, nome, URL, cabeçalhos personalizados, status de conexão e ferramentas habilitadas. Use o menu de estouro do servidor para reconectá-lo ou excluí-lo.

A exclusão de um servidor remove sua configuração e torna suas ferramentas indisponíveis. O histórico de conversa existente é mantido.

## Segurança { #security }

Um servidor MCP pode causar efeitos colaterais externos por meio de suas ferramentas. Conecte apenas os servidores em que você confia, revise a lista de ferramentas e conceda as credenciais mais restritas possíveis. Prefira HTTPS fora de uma rede local confiável.

## Solução de problemas { #troubleshooting }

### Erro de conexão { #connection-error }

- Confirme se o URL pode ser acessado pelo dispositivo Android.
- Verifique se o transporte selecionado corresponde ao servidor.
- Verifique os cabeçalhos de autenticação e os logs do servidor.
- Use **Reconectar** após alterar o servidor.

### Nenhuma ferramenta aparece { #no-tools-appear }

- Confirme se o servidor está ativado e relata **Conectado**.
- Reconecte-se para atualizar a descoberta.
- Abra o editor e certifique-se de que as ferramentas individuais estão habilitadas.

### Uma ferramenta não é oferecida ao modelo { #a-tool-is-not-offered-to-the-model }

O modelo/fornecedor ativo deve suportar a chamada da ferramenta. Verifique também se o servidor e a ferramenta específica estão habilitados.
