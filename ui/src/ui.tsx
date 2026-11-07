import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ButtonHTMLAttributes,
  type HTMLAttributes,
  type InputHTMLAttributes,
  type ReactNode,
  type SelectHTMLAttributes,
  type TextareaHTMLAttributes,
} from "react";
import { Icon, type IconName } from "./icons";

// ---------------------------------------------------------------------------
//  涟漪（Material 的触感反馈）
// ---------------------------------------------------------------------------

interface RippleState {
  id: number;
  x: number;
  y: number;
  size: number;
}

export function useRipple() {
  const [ripples, setRipples] = useState<RippleState[]>([]);
  const counter = useRef(0);

  const onPointerDown = useCallback((event: React.PointerEvent<HTMLElement>) => {
    const rect = event.currentTarget.getBoundingClientRect();
    const size = Math.max(rect.width, rect.height) * 1.9;
    const id = (counter.current += 1);
    const ripple: RippleState = {
      id,
      x: event.clientX - rect.left - size / 2,
      y: event.clientY - rect.top - size / 2,
      size,
    };
    setRipples((current) => [...current, ripple]);
    window.setTimeout(() => {
      setRipples((current) => current.filter((item) => item.id !== id));
    }, 620);
  }, []);

  const nodes = ripples.map((ripple) => (
    <span
      key={ripple.id}
      className="ripple"
      style={{ left: ripple.x, top: ripple.y, width: ripple.size, height: ripple.size }}
    />
  ));

  return { onPointerDown, nodes };
}

// ---------------------------------------------------------------------------
//  按钮
// ---------------------------------------------------------------------------

export type ButtonVariant = "filled" | "tonal" | "outlined" | "text" | "danger" | "success";

interface ButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, "children"> {
  variant?: ButtonVariant;
  icon?: IconName;
  trailingIcon?: IconName;
  loading?: boolean;
  children?: ReactNode;
}

export function Button({
  variant = "filled",
  icon,
  trailingIcon,
  loading = false,
  children,
  className = "",
  disabled,
  ...rest
}: ButtonProps) {
  const { onPointerDown, nodes } = useRipple();
  return (
    <button
      type="button"
      className={`btn btn-${variant}${variant === "filled" ? " ui-button-primary" : ""} ${className}`.trim()}
      disabled={disabled || loading}
      onPointerDown={disabled || loading ? undefined : onPointerDown}
      {...rest}
    >
      {loading ? <span className="spinner" /> : icon ? <Icon name={icon} size={17} /> : null}
      {children}
      {trailingIcon && <Icon name={trailingIcon} size={17} />}
      {nodes}
    </button>
  );
}

export function UIPrimaryButton(props: Omit<ButtonProps, "variant">) {
  return <Button {...props} variant="filled" />;
}

interface IconButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, "children"> {
  icon: IconName;
  label: string;
  size?: number;
  filled?: boolean;
  active?: boolean;
}

export function IconButton({
  icon,
  label,
  size = 18,
  filled,
  active,
  className = "",
  ...rest
}: IconButtonProps) {
  const { onPointerDown, nodes } = useRipple();
  return (
    <button
      type="button"
      className={`icon-btn${active ? " active" : ""} ${className}`.trim()}
      aria-label={label}
      title={label}
      onPointerDown={onPointerDown}
      {...rest}
    >
      <Icon name={icon} size={size} filled={filled} />
      {nodes}
    </button>
  );
}

// ---------------------------------------------------------------------------
//  卡片 / 徽标 / 标签
// ---------------------------------------------------------------------------

export type UICardProps =
  | ({ as: "button" } & ButtonHTMLAttributes<HTMLButtonElement>)
  | ({ as?: "div" | "section" | "article" | "aside" } & HTMLAttributes<HTMLElement>);

export function UICard(props: UICardProps) {
  if (props.as === "button") {
    const { as: Component, className = "", type = "button", ...rest } = props;
    return <Component {...rest} type={type} className={`ui-card ${className}`.trim()} />;
  }
  const { as: Component = "div", className = "", ...rest } = props;
  return <Component {...rest} className={`ui-card ${className}`.trim()} />;
}

export function Card({
  children,
  variant = "filled",
  className = "",
}: {
  children: ReactNode;
  variant?: "filled" | "outlined" | "elevated";
  className?: string;
}) {
  return <section className={`card card-${variant} ui-card ${className}`.trim()}>{children}</section>;
}

export function CardTitle({ children, icon }: { children: ReactNode; icon?: IconName }) {
  return (
    <div className="card-title">
      {icon && <Icon name={icon} size={15} />}
      <span>{children}</span>
    </div>
  );
}

/**
 * 通用设置行：说明在左、控件在右。
 *
 * 为什么单独抽出来：`Switch` / `Slider` 自带行布局，但「分段按钮」「下拉框」
 * 这类控件本身是整条宽度，直接堆在卡片里会让设置页左右不齐、读起来跳。
 * 统一走这一行之后，所有选项的视觉基线一致，加新选项也不会破格式。
 */
export function SettingRow({
  label,
  description,
  children,
  className = "",
}: {
  label: ReactNode;
  description?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  return (
    <div className={`setting-row static${className ? ` ${className}` : ""}`}>
      <span className="setting-text">
        <span className="setting-label">{label}</span>
        {description && <span className="setting-desc">{description}</span>}
      </span>
      <div className="setting-control">{children}</div>
    </div>
  );
}

export function Chip({
  children,
  icon,
  tone = "default",
}: {
  children: ReactNode;
  icon?: IconName;
  tone?: "default" | "primary" | "error" | "warning" | "success";
}) {
  return (
    <span className={`chip chip-${tone}`}>
      {icon && <Icon name={icon} size={13} />}
      {children}
    </span>
  );
}

export function Badge({ children, tone = "primary" }: { children: ReactNode; tone?: string }) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}

// ---------------------------------------------------------------------------
//  表单控件
// ---------------------------------------------------------------------------

export function UIInput({ className = "", ...rest }: InputHTMLAttributes<HTMLInputElement>) {
  return <input {...rest} className={`ui-input ${className}`.trim()} />;
}

interface TextFieldProps extends Omit<InputHTMLAttributes<HTMLInputElement>, "id"> {
  label?: string;
  hint?: string;
  icon?: IconName;
  /** 多行（渲染为 textarea） */
  multiline?: boolean;
}

export function TextField({ label, hint, icon, className = "", multiline, ...rest }: TextFieldProps) {
  const inputClass = `text-field ${className}`.trim();
  return (
    <label className="field">
      {label && <span className="field-label">{label}</span>}
      {multiline ? (
        <span className={`${inputClass} multiline`}>
          <textarea
            rows={3}
            spellCheck={false}
            {...(rest as unknown as TextareaHTMLAttributes<HTMLTextAreaElement>)}
          />
        </span>
      ) : (
        <span className={inputClass}>
          {icon && (
            <span className="text-field-icon">
              <Icon name={icon} size={16} />
            </span>
          )}
          <input {...rest} />
        </span>
      )}
      {hint && <span className="field-hint">{hint}</span>}
    </label>
  );
}

interface SelectProps extends Omit<SelectHTMLAttributes<HTMLSelectElement>, "children"> {
  label?: string;
  children: ReactNode;
}

export function Select({ label, children, className = "", ...rest }: SelectProps) {
  return (
    <label className={`field ${className}`.trim()}>
      {label && <span className="field-label">{label}</span>}
      <span className="select-field">
        <select {...rest}>{children}</select>
        <span className="select-chevron">
          <Icon name="chevronDown" size={14} />
        </span>
      </span>
    </label>
  );
}

export function Switch({
  checked,
  onChange,
  label,
  description,
}: {
  checked: boolean;
  onChange: (value: boolean) => void;
  label: string;
  description?: string;
}) {
  return (
    <label className="setting-row">
      <span className="setting-text">
        <span className="setting-label">{label}</span>
        {description && <span className="setting-desc">{description}</span>}
      </span>
      <button
        type="button"
        role="switch"
        aria-checked={checked}
        aria-label={label}
        className={`switch${checked ? " on" : ""}`}
        onClick={() => onChange(!checked)}
      >
        <span className="switch-thumb" />
      </button>
    </label>
  );
}

export function Slider({
  value,
  min,
  max,
  step,
  onChange,
  label,
  format,
  disabled,
}: {
  value: number;
  min: number;
  max: number;
  step: number;
  onChange: (value: number) => void;
  label: string;
  format?: (value: number) => string;
  disabled?: boolean;
}) {
  const percent = ((value - min) / (max - min)) * 100;
  return (
    <label className={`setting-row${disabled ? " disabled" : ""}`}>
      <span className="setting-text">
        <span className="setting-label">{label}</span>
      </span>
      <span className="slider-wrap">
        <input
          type="range"
          className="slider"
          min={min}
          max={max}
          step={step}
          value={value}
          disabled={disabled}
          aria-label={label}
          style={{ ["--slider-fill" as string]: `${percent}%` }}
          onChange={(event) => onChange(Number(event.target.value))}
        />
        <span className="slider-value">{format ? format(value) : value}</span>
      </span>
    </label>
  );
}

interface SegmentOption<T extends string> {
  value: T;
  label: string;
  icon?: IconName;
  disabled?: boolean;
}

export function Segmented<T extends string>({
  options,
  value,
  onChange,
}: {
  options: SegmentOption<T>[];
  value: T;
  onChange: (value: T) => void;
}) {
  return (
    <div className="segmented" role="group">
      {options.map((option) => (
        <button
          key={option.value}
          type="button"
          disabled={option.disabled}
          className={`segment${option.value === value ? " selected" : ""}`}
          aria-pressed={option.value === value}
          onClick={() => onChange(option.value)}
        >
          {option.icon && <Icon name={option.icon} size={15} />}
          <span>{option.label}</span>
        </button>
      ))}
    </div>
  );
}

/** 页内标签页（HMCL 的二级导航习惯）。 */
export function Tabs<T extends string>({
  tabs,
  value,
  onChange,
}: {
  tabs: { id: T; label: string; icon?: IconName }[];
  value: T;
  onChange: (value: T) => void;
}) {
  return (
    <div className="tabs" role="tablist">
      {tabs.map((tab) => (
        <button
          key={tab.id}
          type="button"
          role="tab"
          aria-selected={tab.id === value}
          className={`tab${tab.id === value ? " selected" : ""}`}
          onClick={() => onChange(tab.id)}
        >
          {tab.icon && <Icon name={tab.icon} size={16} />}
          <span>{tab.label}</span>
        </button>
      ))}
    </div>
  );
}

// ---------------------------------------------------------------------------
//  对话框体系（HMCL 的模态对话框习惯：遮罩 + 面板 + 动作区）
// ---------------------------------------------------------------------------

export interface DialogAction {
  label: string;
  /**
   * 点击动作。
   *
   * 默认点完就关闭对话框；需要「校验不过就留在原地」时返回 `false`
   * （例如提交表单失败时不要关掉让用户重填）。
   */
  onClick?: () => void | boolean;
  variant?: ButtonVariant;
  icon?: IconName;
  autoFocus?: boolean;
}

export interface DialogOptions {
  title: string;
  subtitle?: string;
  children: ReactNode;
  actions?: DialogAction[];
  width?: number;
  dismissable?: boolean;
}

interface DialogState extends DialogOptions {
  id: number;
  close: () => void;
}

interface DialogContextValue {
  showDialog: (options: DialogOptions) => () => void;
  confirm: (options: {
    title: string;
    message: ReactNode;
    confirmLabel?: string;
    cancelLabel?: string;
    danger?: boolean;
  }) => Promise<boolean>;
}

const DialogContext = createContext<DialogContextValue | null>(null);

export function DialogProvider({ children }: { children: ReactNode }) {
  const [dialogs, setDialogs] = useState<DialogState[]>([]);
  const counter = useRef(0);

  const showDialog = useCallback((options: DialogOptions) => {
    const id = (counter.current += 1);
    const close = () => setDialogs((current) => current.filter((item) => item.id !== id));
    setDialogs((current) => [...current, { ...options, id, close }]);
    return close;
  }, []);

  const confirm = useCallback<DialogContextValue["confirm"]>(
    (options) =>
      new Promise((resolve) => {
        const close = (result: boolean) => {
          closeFn();
          resolve(result);
        };
        const closeFn = showDialog({
          title: options.title,
          children: <div className="dialog-message">{options.message}</div>,
          dismissable: false,
          actions: [
            {
              label: options.cancelLabel ?? "取消",
              variant: "text",
              onClick: () => close(false),
            },
            {
              label: options.confirmLabel ?? "确定",
              variant: options.danger ? "danger" : "filled",
              autoFocus: true,
              onClick: () => close(true),
            },
          ],
        });
      }),
    [showDialog],
  );

  const value = useMemo(() => ({ showDialog, confirm }), [showDialog, confirm]);

  return (
    <DialogContext.Provider value={value}>
      {children}
      {dialogs.map((dialog) => (
        <Dialog key={dialog.id} options={dialog} />
      ))}
    </DialogContext.Provider>
  );
}

export function useDialog(): DialogContextValue {
  const value = useContext(DialogContext);
  if (!value) throw new Error("useDialog 必须在 DialogProvider 内使用");
  return value;
}

function Dialog({ options }: { options: DialogState }) {
  const { dismissable = true } = options;

  useEffect(() => {
    if (!dismissable) return;
    const handler = (event: KeyboardEvent) => {
      if (event.key === "Escape") options.close();
    };
    window.addEventListener("keydown", handler);
    return () => window.removeEventListener("keydown", handler);
  }, [dismissable, options]);

  return (
    <div
      className="dialog-overlay"
      onMouseDown={(event) => {
        if (dismissable && event.target === event.currentTarget) options.close();
      }}
    >
      <div className="dialog" style={{ width: options.width ?? 460 }} role="dialog" aria-label={options.title}>
        <header className="dialog-head">
          <div>
            <h2 className="dialog-title">{options.title}</h2>
            {options.subtitle && <p className="dialog-subtitle">{options.subtitle}</p>}
          </div>
          {dismissable && (
            <IconButton icon="close" label="关闭" size={16} onClick={options.close} />
          )}
        </header>
        <div className="dialog-body">{options.children}</div>
        {options.actions && options.actions.length > 0 && (
          <footer className="dialog-actions">
            {options.actions.map((action) => (
              <Button
                key={action.label}
                variant={action.variant ?? "filled"}
                icon={action.icon}
                autoFocus={action.autoFocus}
                onClick={() => {
                  // 任何动作按钮点完都关闭，包括没有 onClick 的「关闭 / 取消 / 知道了」。
                  // 早期版本只在有 onClick 时才关闭，导致这三个按钮点了没反应。
                  if (action.onClick?.() !== false) options.close();
                }}
              >
                {action.label}
              </Button>
            ))}
          </footer>
        )}
      </div>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  进度 / 骨架屏 / 空态
// ---------------------------------------------------------------------------

export function ProgressBar({ value, indeterminate = false }: { value?: number; indeterminate?: boolean }) {
  return (
    <div className={`progress${indeterminate ? " indeterminate" : ""}`} role="progressbar">
      <div className="progress-fill" style={{ width: indeterminate ? undefined : `${value ?? 0}%` }} />
    </div>
  );
}

export function Skeleton({ height = 14, width = "100%" }: { height?: number; width?: string | number }) {
  return <div className="skeleton" style={{ height, width }} />;
}

export function EmptyState({
  icon,
  title,
  description,
  action,
}: {
  icon: IconName;
  title: string;
  description?: ReactNode;
  action?: ReactNode;
}) {
  return (
    <div className="empty-state">
      <div className="empty-icon">
        <Icon name={icon} size={30} />
      </div>
      <div className="empty-title">{title}</div>
      {description && <div className="empty-desc">{description}</div>}
      {action && <div className="empty-action">{action}</div>}
    </div>
  );
}

// ---------------------------------------------------------------------------
//  Snackbar（轻量反馈）
// ---------------------------------------------------------------------------

interface SnackItem {
  id: number;
  message: string;
  tone: "default" | "error";
}

type Notify = (message: string, tone?: "default" | "error") => void;

const SnackbarContext = createContext<Notify>(() => {});

export function SnackbarProvider({ children }: { children: ReactNode }) {
  const [items, setItems] = useState<SnackItem[]>([]);
  const counter = useRef(0);

  const notify = useCallback<Notify>((message, tone = "default") => {
    const id = (counter.current += 1);
    setItems((current) => [...current.slice(-4), { id, message, tone }]);
    window.setTimeout(() => {
      setItems((current) => current.filter((item) => item.id !== id));
    }, 4200);
  }, []);

  const value = useMemo(() => notify, [notify]);

  return (
    <SnackbarContext.Provider value={value}>
      {children}
      <div className="snackbar-host" aria-live="polite">
        {items.map((item) => (
          <div key={item.id} className={`snackbar${item.tone === "error" ? " error" : ""}`}>
            <Icon name={item.tone === "error" ? "error" : "info"} size={16} />
            <span>{item.message}</span>
          </div>
        ))}
      </div>
    </SnackbarContext.Provider>
  );
}

export function useSnackbar(): Notify {
  return useContext(SnackbarContext);
}

// ---------------------------------------------------------------------------
//  列表行（通用横向条目）
// ---------------------------------------------------------------------------

export function ListRow({
  icon,
  title,
  subtitle,
  trailing,
  active,
  onClick,
  className = "",
}: {
  icon?: ReactNode;
  title: ReactNode;
  subtitle?: ReactNode;
  trailing?: ReactNode;
  active?: boolean;
  onClick?: () => void;
  className?: string;
}) {
  return (
    <div
      className={`list-row${active ? " active" : ""}${onClick ? " clickable" : ""} ${className}`.trim()}
      onClick={onClick}
      role={onClick ? "button" : undefined}
      tabIndex={onClick ? 0 : undefined}
      onKeyDown={
        onClick
          ? (event) => {
              if (event.key === "Enter" || event.key === " ") {
                event.preventDefault();
                onClick();
              }
            }
          : undefined
      }
    >
      {icon && <span className="list-row-icon">{icon}</span>}
      <span className="list-row-main">
        <span className="list-row-title">{title}</span>
        {subtitle && <span className="list-row-subtitle">{subtitle}</span>}
      </span>
      {trailing && <span className="list-row-trailing">{trailing}</span>}
    </div>
  );
}

// ---------------------------------------------------------------------------
//  离线 Steve 头像（SVG 像素块，无外部图片依赖）
// ---------------------------------------------------------------------------

export function SteveAvatar({ size = 30 }: { size?: number }) {
  return (
    <span
      className="grid shrink-0 place-items-center overflow-hidden rounded-full bg-surface-container-highest ring-2 ring-white/80"
      style={{ width: size, height: size }}
    >
      <svg viewBox="0 0 8 8" width={size} height={size} shapeRendering="crispEdges">
        <rect width="8" height="8" fill="#c8996c" />
        <rect x="0" y="0" width="8" height="2" fill="#3b2a1a" />
        <rect x="0" y="2" width="1" height="2" fill="#3b2a1a" />
        <rect x="7" y="2" width="1" height="2" fill="#3b2a1a" />
        <rect x="1" y="3" width="2" height="1" fill="#ffffff" />
        <rect x="2" y="3" width="1" height="1" fill="#4b3f8f" />
        <rect x="5" y="3" width="2" height="1" fill="#ffffff" />
        <rect x="5" y="3" width="1" height="1" fill="#4b3f8f" />
        <rect x="3" y="4" width="2" height="1" fill="#a8764e" />
        <rect x="2" y="5" width="4" height="1" fill="#7a4e30" />
        <rect x="3" y="6" width="2" height="1" fill="#c8996c" />
      </svg>
    </span>
  );
}
