# Transcrição de imagens { #image-transcription }

Abrir **Configurações → Transcrição de imagens** para configurar a descrição/transcrição automática da imagem para os modelos que precisam dela.

## Controles { #controls }

- Ative ou desative a transcrição da imagem.
- Selecione o modelo de transcrição.
- Edite o prompt de transcrição.
- Escolha os modelos de bate-papo de destino que devem usar a transcrição.
- Defina o tamanho do lote de 1 a 10 (padrão 3).

O modelo de transcrição selecionado usa a chave da API e o URL base de seu provedor configurado. As imagens e o prompt são enviados a esse provedor quando a transcrição é executada. Nenhum modelo de destino é ativado por padrão, embora a configuração do recurso mestre possa estar habilitada.

Os limites do provedor, o tamanho da imagem e o tamanho do lote afetam a latência e a confiabilidade; Não existe uma garantia universal de precisão para um lote menor.

Consulte [Modelos](models.md) e [Privacidade e segurança](privacy.md).
