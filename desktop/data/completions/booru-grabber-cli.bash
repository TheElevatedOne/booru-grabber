# bash completion for booru-grabber-cli and booru-grabber

_booru_grabber_sites()
{
    booru-grabber-cli --list-sites 2>/dev/null | cut -f1
}

_booru_grabber_cli()
{
    local cur prev
    _init_completion || return

    case $prev in
        -s | --sources)
            COMPREPLY=($(compgen -W "$(_booru_grabber_sites)" -- "$cur"))
            return
            ;;
        -l | --location | --profile | --import-profile)
            _filedir -d
            return
            ;;
        --import-session)
            _filedir '@(har|txt|json)'
            return
            ;;
        --import-browser)
            COMPREPLY=($(compgen -W "$(booru-grabber-cli --list-browsers 2>/dev/null | awk '{print $1}')" -- "$cur"))
            return
            ;;
        -t | --tags | -f | --filename | -u | --user | -w | --password | --tags-blacklist | -r | --postfilter | \
            --tags-format | --proxy | --get-details | --skip-ext | -p | --page | -m | --max | -i | --perpage | --tags-min)
            return
            ;;
    esac
    if [[ $cur == -* ]]; then
        COMPREPLY=($(compgen -W '-h --help -t --tags -s --sources -p --page -m --max -i --perpage -l --location
            -f --filename -u --user -w --password -b --blacklist --tags-blacklist -r --postfilter -n --no-duplicates
            -d --debug --tags-min --tags-format --ignore-error --proxy --no-login -j --json --load-details
            --get-details --load-tag-database --return-count --return-tags --return-pure-tags --return-images
            --download --tags-file --skip-ext --list-sites --profile --portable --import-profile --import-session --import-browser --list-browsers -v --version' -- "$cur"))
    fi
} &&
    complete -F _booru_grabber_cli booru-grabber-cli
