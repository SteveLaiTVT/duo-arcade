FROM node:22-alpine
WORKDIR /app
COPY --chown=node:node package.json package-lock.json ./
RUN npm ci --omit=dev && mkdir /app/data && chown node:node /app/data
COPY --chown=node:node public ./public
COPY --chown=node:node server ./server
USER node
ENV NODE_ENV=production ARCADE_SNAPSHOT_DIR=/app/data/beads
EXPOSE 3000
CMD ["node", "server/index.js"]
