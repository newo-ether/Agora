# Modelos locais { #local-models }

O Agora pode importar modelos de linguagem GGUF para inferências Llama.cpp no dispositivo.

## Importar { #import }

Abra **Configurações → Provedores → Local** e importe um arquivo GGUF. Agora copia o modelo para o armazenamento gerenciado por aplicativos; Um arquivo de projeção multimodal opcional pode ser associado quando suportado. Os modelos importados são ativados automaticamente e podem ser selecionados de **Configurações → Modelos** ou do seletor de modelos de bate-papo.

Escolha **Modelos recomendados** no editor de modelo local ou durante a configuração. Toque no ícone de download para começar. Toque no anel para pausar, em seguida, retome com o ícone Reproduzir ou remova o download parcial com ×.

Escolha entre Qwen3.5 (0.8B, 2B, 4B), Gemma 4 (E2B IT, E4B IT) e MiniCPM5 (1B, 2B). Em dispositivos com memória limitada, tente primeiro QWEN3.5 0.8B ou MiniCPM5 1B. Para Qwen3.5 e Gemma 4, selecione **mmproj** antes de fazer o download para incluir o projetor de visão correspondente para a entrada de imagem. O tamanho e o progresso cobrem ambos os arquivos. Deixe-o desmarcado apenas para texto.

## Configure e use { #configure-and-use }

O contexto específico do modelo e a capacidade de geração dependem do GGUF e da memória disponível do dispositivo. Grandes tamanhos e modelos de contexto exigem mais RAM e podem ser lentos ou falhar em dispositivos restritos.

## Excluir { #delete }

A exclusão de um modelo local importado remove o GGUF gerenciado e o arquivo de projeção associado da Agora. Ele não exclui um arquivo de origem não relacionado fora do armazenamento gerenciado do Agora.

Revise [Modelos](models.md), [Parâmetros de geração](generation.md) e [Privacidade e segurança](privacy.md). Somente a versão F-Droid inclui a caixa de areia Alpine separada. Você não precisa dele para executar modelos com lhama.cpp.
