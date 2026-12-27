type Row = { id: string; parent1: string | null; parent2: string | null; partner: string | null };
export type Relation = "parent" | "partner" | "child" | "sibling";
export const RELATIONS: readonly string[] = ["parent", "partner", "child", "sibling"];

/**
 * How a new person [id] joins the tree next to [of]. Only new people are ever attached, so nobody can become their own ancestor.
 * Returns the new person's own links and the changes to others, or what is in the way.
 * ponytail: one partner each; a list of partners if someone needs a second marriage.
 */
export function attach(id: string, of: Row, relation: Relation, all: Row[]): { own: Omit<Row, "id">; others: { id: string; set: Partial<Omit<Row, "id">> }[] } | string {
  const own: Omit<Row, "id"> = { parent1: null, parent2: null, partner: null };
  const others: { id: string; set: Partial<Omit<Row, "id">> }[] = [];
  if (relation === "parent") {
    if (of.parent1 && of.parent2) return "Both parents are already there";
    const other = of.parent1 ?? of.parent2;
    // Brothers and sisters who share the parent already there get the new one too
    for (const c of all) if (c.id === of.id || (other && [c.parent1, c.parent2].includes(other) && !(c.parent1 && c.parent2))) others.push({ id: c.id, set: c.parent1 ? { parent2: id } : { parent1: id } });
    if (other && !all.find((p) => p.id === other)?.partner) { own.partner = other; others.push({ id: other, set: { partner: id } }); }
  } else if (relation === "partner") {
    if (of.partner) return "Their partner is already there";
    own.partner = of.id;
    others.push({ id: of.id, set: { partner: id } });
    for (const c of all) if ([c.parent1, c.parent2].includes(of.id) && !(c.parent1 && c.parent2)) others.push({ id: c.id, set: c.parent1 ? { parent2: id } : { parent1: id } });
  } else if (relation === "child") {
    own.parent1 = of.id; own.parent2 = of.partner;
  } else {
    if (!of.parent1 && !of.parent2) return "Add a parent first";
    own.parent1 = of.parent1; own.parent2 = of.parent2;
  }
  return { own, others };
}
