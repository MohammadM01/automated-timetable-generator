import { test, expect } from "@playwright/test";

for (const width of [360, 390, 1440]) {
  test(`White theme, saved choice and navigation at ${width}px`, async ({ page }) => {
    await page.setViewportSize({width, height: 850});
    await page.emulateMedia({ colorScheme: "dark" });
    await page.goto("/");
    const html = page.locator("html");
    const toggle = (mode: string) => page.getByRole("button", { name: `Switch to ${mode} mode` });
    await expect(toggle("dark")).toBeVisible();
    await expect(html).not.toHaveClass(/\bdark\b/);
    await expect(page.locator('link[rel="icon"]')).toHaveAttribute("href", "/ism-mark.svg");
    await expect(page.locator(".ism-hero img")).toHaveJSProperty("complete", true);
    expect(await page.locator(".ism-hero img").evaluate((el: HTMLImageElement) => el.naturalWidth)).toBeGreaterThan(0);
    if (width < 1024) {
      await page.getByRole("button", { name: "Open menu" }).click();
      await page.getByRole("button", { name: "Close menu" }).click();
    }
    await toggle("dark").click();
    await expect(html).toHaveClass(/\bdark\b/);
    await page.reload();
    await expect(toggle("light")).toBeVisible();
    await page.goto("/login");
    await expect(html).toHaveClass(/\bdark\b/);
    await toggle("light").click();
    await page.reload();
    await expect(toggle("dark")).toBeVisible();
    await expect(html).not.toHaveClass(/\bdark\b/);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  });
}
