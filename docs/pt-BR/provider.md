# Provedores de API { #api-providers }

Abra **Configurações → Provedores** e selecione um provedor para editar seu terminal, protocolo, credenciais ou modelos locais.

## Provedores integrados { #built-in-providers }

Agora Inclui configurações para OpenAI, Anthropic, Google Gemini, DeepSeek, DashScope/Qwen, OpenRouter, OpenCode go, groq, Ollama e modelos locais. Os catálogos de provedores e o comportamento do terminal podem mudar independentemente do aplicativo.

Para um provedor remoto, o campo URL base mostra seu padrão integrado eficaz quando nenhuma substituição é armazenada. Provedores sem um terminal integrado podem mostrar um espaço reservado. Uma substituição em branco resolve de volta ao padrão do provedor, onde existe. As edições do URL de base são salvas automaticamente após uma pausa de 500 ms; Não há nenhuma ação separada de salvamento.

### Entrar na conta { #account-sign-in }

Escolha **Conta ChatGPT** ou **Conta DeepSeek** para fazer login com o serviço correspondente. ChatGPT A conta sempre usa a API de respostas. Modelos disponíveis, níveis de pensamento e níveis de serviço dependem do provedor e do modelo. **Rápido** Altera a camada de serviço separadamente do esforço de pensamento.

## Provedores personalizados { #custom-providers }

Um terminal personalizado pode usar um protocolo OpenAI compatível, Google ou Anthropic. Configure sua URL base e protocolo para corresponder ao servidor. A sincronização do modelo segue o protocolo selecionado e os modelos ainda podem ser adicionados manualmente quando a descoberta não estiver disponível.

**Responses API** Alterna as conclusões do chat para o terminal `/responses` do provedor. Ele está disponível para o provedor OpenAI integrado e provedores personalizados usando o protocolo compatível com OpenAI.

## Chaves da API { #api-keys }

Um provedor pode armazenar várias chaves de API nomeadas. Selecione o botão de opção ao lado de uma tecla para torná-lo ativo para aquele provedor. As chaves podem ser adicionadas, editadas ou excluídas de forma independente.

As chaves da API são armazenadas em preferências e não no banco de dados de conversação da sala. `SecretCrypto` Normalmente aplica um envelope AES-256-GCM do Android Keystore, mas o texto simples legado permanece legível e a falha de criptografia volta ao texto simples, em vez de perder o valor. As solicitações enviam a credencial ativa apenas para o destino configurado quando necessário. Como o URL de base determina o servidor contatado, verifique cuidadosamente os terminais personalizados.

## OpenAI Prompt Cache { #openai-prompt-caching }

A conta OpenAI e ChatGPT enviam o mesmo ID de conversação que `prompt_cache_key` em turnos comuns e chamadas de ferramentas. Em um terminal compatível com OpenAI, use **Avançado → Cache** para controlar essa chave. Desligá-lo omite a chave e mantém o formato de mensagem do sistema usual do terminal.

Para GPT-6.2 e posterior, a Agora coloca a orientação reutilizável no início como uma mensagem do desenvolvedor. Os terminais personalizados habilitados para OpenAI e Cache usam esse layout em ambas as APIs. O serviço decide quantos tokens ele pode reutilizar. Alterações no modelo, ferramentas ou instruções iniciais podem reduzir as leituras de cache. Veja [OpenAI Prompt Cache](https://developers.openai.com/api/docs/guides/prompt-caching).

## Anthropic Cache { #anthropic-cache }

Para os provedores Anthropic internos e personalizados, usando o protocolo Anthropic, **Avançado** aparece abaixo das chaves da API. **Cache** está ativado por padrão. Enquanto ativado, **Duração do cache** oferece **5m** e **1h**, com **1h** selecionado por padrão. Cada provedor salva as alterações imediatamente.

Desativar o cache omite o marcador de solicitação `cache_control` de nível superior da Agora e mantém a duração selecionada para mais tarde. Ele não desativa o cache adicionado por um relé. Combine a duração com sua política de retransmissão ou desligue o marcador de Agora quando o relé gerencia o armazenamento em cache. Alterar um provedor personalizado para outro protocolo oculta esses controles sem apagar seus valores.

## Modelos locais { #local-models }

O provedor **Local** importa os modelos de bate-papo dos arquivos GGUF. Cada entrada tem um ID e um alias do modelo, tamanho do contexto, temperatura, topo P e configuração máxima do token de saída. Um projetor de visão opcional (`.mmproj`) adiciona suporte a visão e é mostrado na linha do modelo.

Use **Retenção do modelo ocioso** em Avançado para escolher quanto tempo um modelo local não utilizado permanece carregado antes que o Agora o descarrega. A exclusão de uma entrada local remove o modelo de propriedade do aplicativo e as cópias do projetor. Quando uma edição substitui ou remove um projetor, o Agora remove a cópia do projetor antigo.

As exportações opcionais podem incluir segredos do provedor, mas esses segredos não são criptografados dentro do arquivo. Consulte [Modelos](models.md), [Modelos locais](local-model.md), [Importar e exportar](import-export.md) e [Privacidade e segurança](privacy.md).
