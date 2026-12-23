import {defineConfig} from 'vite';
import jahiaFederationPlugin from '@jahia/vite-federation-plugin';
import sbom from 'rollup-plugin-sbom';

export default defineConfig({
    build: {
        outDir: 'src/main/resources/javascript/apps'
    },
    plugins: [
        jahiaFederationPlugin({
            exposes: {
                './init': './src/javascript/init.js'
            }
        }),
        sbom({specVersion: '1.4', rootComponentType: 'library', outDir: 'bom'})
    ]
});
