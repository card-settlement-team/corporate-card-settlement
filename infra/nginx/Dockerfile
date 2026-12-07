FROM nginx:1.27-alpine

RUN apk add --no-cache apache2-utils openssl gettext \
    && mkdir -p /etc/nginx/certs /etc/nginx/auth /etc/nginx/templates

COPY default.conf.template /etc/nginx/templates/default.conf.template
COPY entrypoint.sh /usr/local/bin/nginx-entrypoint.sh
RUN chmod +x /usr/local/bin/nginx-entrypoint.sh

EXPOSE 80 443

ENTRYPOINT ["/usr/local/bin/nginx-entrypoint.sh"]
