# Chamadas de ferramentas { #agentic-tools }

O Agora pode permitir que um modelo chame ferramentas em passagens de várias gerações.

## Recursos disponíveis { #available-capabilities }

Dependendo das configurações, construção e suporte ao provedor, as ferramentas incluem:

- Pesquisa na web
- geração de imagens
- Memória ativa e salva
- Pesquisa de conversas anteriores
- MCP Servidores
- Automação de tarefas e loops
- Comandos remotos Conch/SSH, gerenciamento de trabalho durável, operações de arquivos e `file_view_image`
- O F-Droid Alpine Sandbox

## Uso do telefone { #phone-use }

Em Configurações → Ferramentas → Uso do telefone, **Máximo de capturas de tela** o padrão é 5. O controle deslizante oferece 1 a 16 imagens, com **Sem limite** à direita de 16. Um limite numérico envia apenas as imagens mais recentes das ferramentas de telefone integradas; ilimitado remove esse limite de contagem. As mudanças se aplicam às novas gerações. Nenhuma das opções exclui capturas de tela da conversa ou afeta os anexos do usuário, imagens geradas ou imagens de outras ferramentas.

## Pergunte ao usuário { #ask-user }

As configurações de interação controlam se o modelo pode fazer uma pergunta. Perguntas de bloqueio Aguarde sua resposta por cinco minutos por padrão. O controle deslizante de tempo limite tem sete predefinições: 1, 2, 5, 10, 15, 30 e 60 minutos, e salva ao liberar. Um conjunto de perguntas compartilha um tempo limite. Quando expira, as respostas enviadas são mantidas e as outras perguntas retornam sem resposta. As perguntas sem bloqueio permanecem disponíveis enquanto o modelo continua funcionando. As mudanças se aplicam às novas gerações.

## Permissões e padrões { #permissions-and-defaults }

Pesquisa na Web, memória ativa, memória salva, acesso de conversação passada e a permissão global do shell são habilitadas por padrão. As chamadas do shell ainda exigem um dispositivo configurado e sua política de confirmação permanece autorizada. As ferramentas de automação são desativadas por padrão. A disponibilidade do MCP é controlada por servidor e por ferramenta.

As chamadas de ferramentas e os resultados tornam-se parte do protocolo de conversação e podem ser enviados para o modelo selecionado em passes subsequentes. As ferramentas externas recebem os argumentos necessários para sua chamada. Revise cada servidor e permissão antes de ativá-lo.

As credenciais de geração e incorporação de imagens vêm de seus provedores selecionados; Eles não são segredos de ferramentas universais separados. Consulte [MCP](mcp.md), [Automação](automation.md), [Shell remoto (Conch)](shell.md) e [Privacidade e segurança](privacy.md).
