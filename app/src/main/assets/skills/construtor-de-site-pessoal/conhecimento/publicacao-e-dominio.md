# Publicação e domínio

## Checklist antes de publicar
- [ ] <title> e <meta name="description">
- [ ] Open Graph (og:title, og:description, og:image)
- [ ] favicon
- [ ] imagens comprimidas (< 300 KB cada)
- [ ] links testados; e-mail com mailto:

## Opções gratuitas
- GitHub Pages: repositório público, Settings → Pages, branch main.
- Netlify / Cloudflare Pages: arrastar a pasta ou ligar ao repositório.

## DNS comum
- Domínio raiz: registros A/ALIAS conforme o provedor.
- www: CNAME para o endereço do provedor.
- Propagação: até 24–48 h; HTTPS é emitido automaticamente.
