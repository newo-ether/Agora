# Proxy de red { #network-proxy }

Abra **Ajustes → Proxy de red** para enrutar el tráfico de clientes HTTP compartidos de Agora a través de un proxy configurado.

## Alcance { #scope }

El proxy puede afectar las solicitudes de los proveedores, la sincronización de modelos, la búsqueda web, MCP a través de HTTP, actualizaciones de comprobaciones y los informes de clasificación/crash enviados explícitamente cuando esas rutas usan el cliente compartido. No es un proxy transparente:

- Conexiones SSH directas
- Inferencia local de llama.cpp
- Procesos y networking dentro del Sandbox Alpine

El destino aún puede ver metadatos de tráfico y el operador de proxy puede observar el tráfico de acuerdo con el cifrado del transporte.

## Autenticación y omisión { #authentication-and-bypass }

Configure el tipo de proxy, el host, el puerto, el nombre de usuario/contraseña opcional y las reglas de omisión aceptadas por la interfaz de usuario. Pruebe la ruta antes de confiar en ella. Una contraseña de proxy se incluye en una exportación de Agora solo si se selecciona explícitamente la categoría Secretos/API-Key.

ver [Privacidad y seguridad](privacy.md).
