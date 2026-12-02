import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';

const site = process.env.SITE_URL || 'https://wsafight.github.io';
const base = process.env.BASE_PATH || '/';

export default defineConfig({
  site,
  base,
  integrations: [
    starlight({
      title: 'Kweave',
      description: '面向 Kuikly 生态的纯 Kotlin Multiplatform (KMP) 服务端驱动布局引擎（Server-Driven UI）',
      defaultLocale: 'root',
      locales: {
        root: {
          label: '简体中文',
          lang: 'zh-CN',
        },
      },
      logo: {
        src: './src/assets/kweave-logo.svg',
        replacesTitle: false,
      },
      favicon: '/favicon.svg',
      social: [
        {
          icon: 'github',
          label: 'GitHub',
          href: 'https://github.com/wsafight/kweave',
        },
      ],
      editLink: {
        baseUrl: 'https://github.com/wsafight/kweave/edit/main/site/',
      },
      customCss: ['./src/styles/custom.css'],
      sidebar: [
        {
          label: '开始使用',
          items: [
            { label: '快速上手', slug: 'docs/getting-started' },
            { label: '在线 Playground', link: '/playground/' },
            { label: '后端 JSON 契约与校验', slug: 'docs/backend-contract' },
            { label: '服务端 DSL Builder', slug: 'docs/dsl-builder' },
            { label: '自定义组件与 UI 覆盖', slug: 'docs/custom-ui' },
          ],
        },
        {
          label: '组件与主题',
          items: [
            { label: '内置语义组件与 Pure Pipes', slug: 'docs/builtin-components' },
            { label: '主题定制与 Design Token', slug: 'docs/theming-and-tokens' },
          ],
        },
        {
          label: '核心规范与架构',
          items: [
            { label: 'DSL 规范与设计系统', slug: 'docs/dsl-spec' },
            { label: '技术架构与工程化', slug: 'docs/architecture' },
          ],
        },
        {
          label: '工程化、合规与路线',
          items: [
            { label: '可观测性、调试与性能优化', slug: 'docs/observability-and-debugging' },
            { label: '合规性与安全边界', slug: 'docs/security-and-compliance' },
            { label: '需求定位、风险与落地路线', slug: 'docs/roadmap' },
          ],
        },
      ],
    }),
  ],
});
