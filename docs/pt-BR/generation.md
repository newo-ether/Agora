# Parâmetros de geração { #generation }

Abra **Configurações → Geração** para configurar os parâmetros de solicitação padrão. As substituições específicas da conversa podem substituir esses valores.

## Parâmetros comuns { #common-parameters }

- A temperatura controla a aleatoriedade.
- O topo P limita a massa de probabilidade acumulada.
- Top K limita os tokens de candidatos, quando suportados.
- Os tokens de saída máxima limitam a resposta gerada.
- As penalidades de frequência e presença desencorajam a repetição quando apoiadas.

O Agora envia apenas parâmetros suportados pelo protocolo do provedor selecionado.

## Raciocínio { #thinking }

Ative um orçamento de pensamento e escolha um orçamento de token ou um nível de raciocínio suportado: **Muito baixo**, **Baixa**, **Média**, **Alta**, **Muito alto** ou **Máximo**. O suporte ao provedor e ao modelo varia; Os controles não suportados podem ser ignorados ou traduzidos por esse adaptador de provedor.

## Nível de serviço compatível com OpenAI { #openai-compatible-service-tier }

Para terminais compatíveis, a camada de serviço pode ser **Desativado**, **Automático**, **Padrão**, **Flexível** ou **Rápido**. Disponibilidade, latência e faturamento são controlados pelo provedor.

## Qualidade da imagem { #image-quality }

A qualidade da imagem se aplica a novas imagens Agora Prepara-se para a entrada do modelo, incluindo anexos, imagens de ferramentas, imagens geradas, capturas de tela do telefone, páginas de PDF e quadros de vídeo. Escolha a luz (1024 px/jpeg 75), balanceada (2048 px/jpeg 80, padrão), alta (4096 px/jpeg 95) ou custom. Custom suporta uma aresta mais longa de 128 a 8.192 px e qualidade JPEG de 1 a 100. As configurações são salvas imediatamente; Valores personalizados permanecem disponíveis ao alternar predefinições. Imagens com transparência usam PNG. As imagens raster existentes nunca são ampliadas.

A mudança de qualidade afeta o processamento subsequente. Anexos, histórico e solicitações realizadas em fila ou tentativas concluídas mantêm seus bytes de imagem existentes. Os lotes de PDF e vídeo mantêm a qualidade selecionada quando o processamento é iniciado. As imagens de sessão remota preservam seus bytes originais recebidos.

## Configurações relacionadas { #related-settings }

O orçamento de contexto e Compact são configurados separadamente em [Contexto](context.md). Os títulos automáticos usam [Geração de títulos](title-generation.md) e os padrões específicos da imagem usam [Geração de imagens](image-generation.md).
