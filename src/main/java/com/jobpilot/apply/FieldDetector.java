package com.jobpilot.apply;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.microsoft.playwright.ElementHandle;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;

/** Finds and labels the fields (questions, file inputs, dropdown menus) on an open application form. */
final class FieldDetector {

    /** One question found on the page. */
    record Field(String key, String kind, String label, boolean required, boolean filled, List<String> options) {
    }

    private final Page page;

    FieldDetector(Page page) {
        this.page = page;
    }

    static String fileHint(ElementHandle input) {
        return String.valueOf(input.evaluate(
                "e => [e.id, e.name, e.getAttribute('aria-label'), e.getAttribute('aria-labelledby') && "
                        + "document.getElementById(e.getAttribute('aria-labelledby'))?.innerText, "
                        + "e.closest('fieldset,div[class*=field],div[class*=upload],label')?.innerText]"
                        + ".filter(Boolean).join(' ').toLowerCase()"));
    }

    /**
     * The options of the menu this dropdown opened. Scoped to its own listbox (aria-controls), because pages
     * also keep hidden option lists around, e.g. the phone-number country picker with 245 entries.
     */
    Locator menuOf(Locator input) {
        String listbox = input.getAttribute("aria-controls");
        if (listbox != null && !listbox.isBlank() && page.locator("[id='" + listbox.replace("'", "\\'") + "']").count() > 0) {
            return page.locator("[id='" + listbox.replace("'", "\\'") + "'] [role=option]");
        }
        return page.locator("[role=option]:visible");
    }

    /** Option texts in order; empty text and "No options" become "" so indexes still match the locator. */
    static List<String> texts(Locator opts) {
        // one snapshot: lists that load as you type change between separate reads
        List<String> out = new ArrayList<>();
        for (String raw : opts.allInnerTexts()) {
            String t = raw.strip();
            out.add(t.isEmpty() || t.equalsIgnoreCase("no options") || t.toLowerCase().startsWith("loading") ? "" : t);
        }
        return out.size() > 300 ? out.subList(0, 300) : out;
    }

    @SuppressWarnings("unchecked")
    List<Field> discover() {
        Object res = page.evaluate("""
                () => {
                  const out = [], seen = new Set();
                  const clean = s => (s || '').replace(/[\\*✱]/g, '').replace(/\\s+/g, ' ').trim();
                  const labelOf = e => {
                    let t = '';
                    if (e.id) { const l = document.querySelector(`label[for="${CSS.escape(e.id)}"]`); if (l) t = l.innerText; }
                    if (!t && e.getAttribute('aria-labelledby'))
                      t = e.getAttribute('aria-labelledby').split(' ').map(i => document.getElementById(i)?.innerText || '').join(' ');
                    if (!t) t = e.getAttribute('aria-label') || '';
                    if (!t) t = e.closest('fieldset')?.querySelector('legend')?.innerText || '';
                    if (!t) t = e.closest('.application-question')?.querySelector('.application-label, .text')?.innerText || '';
                    if (!t) t = e.closest('label')?.innerText || '';
                    return t;
                  };
                  const filledCombo = e => {
                    let c = e;
                    for (let i = 0; i < 6 && c; i++) {
                      c = c.parentElement;
                      if (c && c.querySelector('[class*="single-value"],[class*="singleValue"],[class*="multi-value"],[class*="multiValue"]')) return true;
                    }
                    return false;
                  };
                  for (const e of document.querySelectorAll('input, textarea, select')) {
                    const type = (e.type || '').toLowerCase();
                    if (['hidden', 'file', 'submit', 'button', 'search', 'image', 'reset'].includes(type)) continue;
                    if (e.name === 'g-recaptcha-response' || (!e.id && !e.name)) continue;
                    if (e.closest('[aria-hidden="true"]') || e.closest('.iti__country-container')) continue;
                    let kind, key, filled, options = [];
                    if (type === 'radio' || type === 'checkbox') {
                      if (!e.name || seen.has('n:' + e.name)) continue;
                      seen.add('n:' + e.name);
                      key = `input[name="${CSS.escape(e.name)}"]`;
                      const group = [...document.querySelectorAll(key)];
                      kind = type;
                      filled = group.some(g => g.checked);
                      options = group.map(g => clean((g.id && document.querySelector(`label[for="${CSS.escape(g.id)}"]`)?.innerText)
                                                     || g.closest('label')?.innerText || g.value));
                      let label = clean(e.closest('fieldset')?.querySelector('legend')?.innerText
                                        || e.closest('.application-question')?.querySelector('.application-label, .text')?.innerText
                                        || (group.length === 1 ? labelOf(e) : ''));
                      const required = group.some(g => g.required || g.getAttribute('aria-required') === 'true')
                                       || /\\*|✱/.test(e.closest('fieldset, .application-question')?.innerText?.split('\\n')[0] || '');
                      out.push({ key, kind, label, required, filled, options });
                      continue;
                    }
                    if (!e.id && seen.has('n:' + e.name)) continue;
                    key = e.id ? `#${CSS.escape(e.id)}` : `[name="${CSS.escape(e.name)}"]`;
                    if (seen.has(key)) continue;
                    seen.add(key);
                    const rawLabel = labelOf(e);
                    const label = clean(rawLabel);
                    const required = e.required || e.getAttribute('aria-required') === 'true' || /[\\*✱]/.test(rawLabel);
                    if (e.tagName === 'SELECT') {
                      kind = 'select';
                      options = [...e.options].map(o => clean(o.text)).filter(t => t && !/^(select|choose|--|please select)/i.test(t));
                      filled = e.selectedIndex > 0 && !!e.value;
                    } else if (e.getAttribute('role') === 'combobox' || (e.className || '').toString().includes('select__input')) {
                      kind = 'combobox';
                      filled = filledCombo(e);
                    } else {
                      kind = e.tagName === 'TEXTAREA' ? 'textarea' : 'text';
                      filled = !!(e.value && e.value.trim());
                    }
                    out.push({ key, kind, label, required, filled, options });
                  }
                  return out;
                }
                """);
        List<Field> fields = new ArrayList<>();
        if (res instanceof List<?> list) {
            for (Object o : list) {
                Map<String, Object> m = (Map<String, Object>) o;
                fields.add(new Field((String) m.get("key"), (String) m.get("kind"), String.valueOf(m.get("label")),
                        Boolean.TRUE.equals(m.get("required")), Boolean.TRUE.equals(m.get("filled")),
                        (List<String>) m.getOrDefault("options", List.of())));
            }
        }
        return fields;
    }
}
