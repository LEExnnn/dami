FROM node:22-alpine
WORKDIR /srv
RUN mkdir /data && chown node:node /data
COPY --chown=node:node app.mjs backup.mjs ./
ENV HOST=0.0.0.0 PORT=8433 DAMI_DATA=/data BEHIND_PROXY=yes
USER node
EXPOSE 8433
HEALTHCHECK --interval=30s --timeout=4s --start-period=5s --retries=3 CMD node -e "fetch('http://127.0.0.1:8433/health').then(r=>process.exit(+!r.ok)).catch(()=>process.exit(1))"
CMD ["node","--no-warnings","app.mjs","serve"]
