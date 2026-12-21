import { defineConfig } from '@rspack/cli';
import { rspack } from '@rspack/core';
import { securityHeaders } from '@erp/security-headers';
import { ModuleFederationPlugin } from '@module-federation/enhanced/rspack';

// dev only differs by the HMR socket (design D2/D3)
const headers = (ws: string[]) => ({
  'Access-Control-Allow-Origin': '*',
  ...securityHeaders({ wsOrigins: ws }),
});
const port = Number(process.env.CUSTOMERS_MFE_PORT ?? 3002);

export default defineConfig({
  entry: './src/index.ts',
  output: { publicPath: 'auto', clean: true },
  // @rspack/cli enables lazyCompilation for web dev; it defers the async ./bootstrap chunk and races cold loads
  lazyCompilation: false,
  experiments: { css: true },
  resolve: { extensions: ['.ts', '.tsx', '.js'] },
  module: {
    rules: [
      { test: /\.css$/, type: 'css/auto' },
      {
        test: /\.tsx?$/,
        exclude: /node_modules/,
        loader: 'builtin:swc-loader',
        options: {
          jsc: {
            parser: { syntax: 'typescript', tsx: true },
            transform: { react: { runtime: 'automatic' } },
          },
        },
      },
    ],
  },
  plugins: [
    new ModuleFederationPlugin({
      name: 'customers',
      filename: 'remoteEntry.js',
      exposes: { './App': './src/App.tsx' },
      shared: {
        react: { singleton: true },
        'react-dom': { singleton: true },
        'react-router': { singleton: true },
        '@erp/auth': { singleton: true },
        '@erp/icons': { singleton: true },
        '@erp/ui': { singleton: true },
      },
      dts: false,
    }),
    new rspack.HtmlRspackPlugin({ template: './index.html', publicPath: '/' }),
  ],
  devServer: {
    host: '127.0.0.1',
    port,
    // the shell loads these assets cross-origin
    headers: headers([`ws://localhost:${port}`]),
    client: { webSocketURL: `ws://localhost:${port}/ws` },
    historyApiFallback: true,
    proxy: [
      {
        context: ['/api', '/oauth2', '/login', '/logout'],
        target: process.env.ERP_GATEWAY_URL ?? 'http://localhost:8080',
        xfwd: true,
      },
    ],
  },
  preview: {
    host: '127.0.0.1',
    port,
    headers: headers([]),
    historyApiFallback: true,
  },
});
