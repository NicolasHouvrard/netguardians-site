package com.logicielpourtous.site.features.pages;

import jakarta.persistence.*;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "menu_items", schema = "public")
public class MenuItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String label;

    @Column
    private String url;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "page_id")
    private PublicPage linkedPage;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    private MenuItem parent;

    @OneToMany(mappedBy = "parent", cascade = CascadeType.ALL)
    @OrderBy("sortOrder ASC")
    private List<MenuItem> children = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "menu_position")
    private MenuPosition position = MenuPosition.MAIN;

    @Column
    private String target = "_self";

    @Column(name = "sort_order")
    private int sortOrder = 0;

    @Column
    private boolean active = true;

    /**
     * Returns the effective URL for this menu item.
     * Priority: explicit url → linked page slug → "#"
     * Une adresse explicite n'est reprise que si elle a une forme attendue
     * (voir {@link #estAdresseAttendue(String)}) ; sinon on renvoie "#".
     */
    public String getResolvedUrl() {
        if (url != null && !url.isBlank()) {
            return estAdresseAttendue(url) ? url : "#";
        }
        if (linkedPage != null) {
            return "/" + linkedPage.getSlug();
        }
        return "#";
    }

    /**
     * Liste blanche : chemin du site (un seul « / » initial), ancre, http://, https://,
     * mailto: ou tel: (schéma insensible à la casse). Aucun espace ni caractère de contrôle,
     * et pas d'antislash (certains navigateurs le traitent comme une barre).
     */
    private static boolean estAdresseAttendue(String adresse) {
        for (int i = 0; i < adresse.length(); i++) {
            char c = adresse.charAt(i);
            if (Character.isISOControl(c) || Character.isWhitespace(c)
                    || Character.isSpaceChar(c) || c == '\\') {
                return false;
            }
        }
        if (adresse.startsWith("/")) {
            return !adresse.startsWith("//");
        }
        if (adresse.startsWith("#")) {
            return true;
        }
        String minuscules = adresse.toLowerCase(java.util.Locale.ROOT);
        return minuscules.startsWith("http://") || minuscules.startsWith("https://")
                || minuscules.startsWith("mailto:") || minuscules.startsWith("tel:");
    }

    // Getters & Setters

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public PublicPage getLinkedPage() { return linkedPage; }
    public void setLinkedPage(PublicPage linkedPage) { this.linkedPage = linkedPage; }

    public MenuItem getParent() { return parent; }
    public void setParent(MenuItem parent) { this.parent = parent; }

    public List<MenuItem> getChildren() { return children; }
    public void setChildren(List<MenuItem> children) { this.children = children; }

    public MenuPosition getPosition() { return position; }
    public void setPosition(MenuPosition position) { this.position = position; }

    /** Seules les cibles « _self » et « _blank » sont renvoyées ; toute autre valeur donne « _self ». */
    public String getTarget() { return "_blank".equals(target) ? "_blank" : "_self"; }
    public void setTarget(String target) { this.target = target; }

    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
