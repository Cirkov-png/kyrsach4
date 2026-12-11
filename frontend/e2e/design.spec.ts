import AxeBuilder from '@axe-core/playwright'
import { expect, test } from '@playwright/test'

test('entry layout, Cyrillic font, keyboard focus and reduced motion', async ({ page }, testInfo) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/')
    await expect(page.getByRole('heading', { name: 'Войти в кабинет', exact: true })).toBeVisible()
    await page.evaluate(() => document.fonts.ready)
    expect(await page.evaluate(() => document.fonts.check('16px "Golos Text"', 'Исследование'))).toBe(true)
    expect(await page.evaluate(() => Array.from(document.fonts).some((font) => font.family.replaceAll('"', '') === 'Golos Text' && font.status === 'loaded'))).toBe(true)
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
    const scan = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa']).analyze()
    expect(scan.violations.map(({ id, nodes }) => ({ id, targets: nodes.map((node) => node.target) }))).toEqual([])
    await page.screenshot({ path: testInfo.outputPath(`login-${width}.png`), fullPage: true })
    await page.getByLabel('Электронная почта', { exact: true }).focus()
    expect(await page.getByLabel('Электронная почта', { exact: true }).evaluate((element) => getComputedStyle(element).outlineStyle)).not.toBe('none')
    const transition = await page.getByRole('button', { name: 'Войти', exact: true }).evaluate((element) => getComputedStyle(element).transitionDuration)
    expect(transition).toBe('0s')
    await page.getByRole('button', { name: 'Создать аккаунт', exact: true }).click()
    await expect(page.getByLabel('Имя профиля', { exact: true })).toBeVisible()
    const registration = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa']).analyze()
    expect(registration.violations.map(({ id }) => id)).toEqual([])
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  }
})
